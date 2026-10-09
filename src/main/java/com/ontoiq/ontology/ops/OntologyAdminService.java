package com.ontoiq.ontology.ops;

import com.ontoiq.benchmark.BenchmarkRunner;
import com.ontoiq.ontology.OntologyPipeline;
import com.ontoiq.ontology.OntologyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * 本体运维门面：before 校验 -> 写（事务）-> 热加载 -> after 校验 -> 报告。
 * 门面自身不开事务：写事务边界在 OntologyWriteService，提交后失败不回滚只上报。
 *
 */
@Service
public class OntologyAdminService {

    private static final Logger log = LoggerFactory.getLogger(OntologyAdminService.class);

    private static final int RECENT_CHANGES_LIMIT = 50;

    private final OntologyWriteService writeService;
    private final OntologyRepository repository;
    private final OntologyPipeline pipeline;
    private final BenchmarkRunner benchmarkRunner;
    private final CoverageScanner coverageScanner;
    private final OntologyAdminQueryService queryService;
    /** 运维写操作互斥锁：确保变更前基准验证、写入、热重载与变更后验证为原子互斥流程 */
    private final java.util.concurrent.locks.ReentrantLock opsLock = new java.util.concurrent.locks.ReentrantLock();

    @Autowired
    public OntologyAdminService(OntologyWriteService writeService, OntologyRepository repository,
            OntologyPipeline pipeline, BenchmarkRunner benchmarkRunner, CoverageScanner coverageScanner,
            OntologyAdminQueryService queryService) {
        this.writeService = writeService;
        this.repository = repository;
        this.pipeline = pipeline;
        this.benchmarkRunner = benchmarkRunner;
        this.coverageScanner = coverageScanner;
        this.queryService = queryService;
    }

    public OntologyAdminService(OntologyWriteService writeService, OntologyRepository repository,
            OntologyPipeline pipeline, BenchmarkRunner benchmarkRunner, CoverageScanner coverageScanner,
            JdbcTemplate jdbc) {
        this(writeService, repository, pipeline, benchmarkRunner, coverageScanner,
                new OntologyAdminQueryService(jdbc));
    }

    public Map<String, Object> createInstance(OpsRequests.CreateInstanceBody body) {
        return applyWithValidation(() -> writeService.createInstance(body.getClassCode(), body.getCode(),
                body.getNameCn(), body.getRemark(), body.getSynonyms(), body.getMapping()));
    }

    public Map<String, Object> updateInstance(OpsRequests.UpdateInstanceBody body) {
        return applyWithValidation(() -> writeService.updateInstance(body.getCode(),
                body.getNameCn(), body.getRemark()));
    }

    public Map<String, Object> deleteInstance(String code) {
        return applyWithValidation(() -> writeService.deleteInstance(code));
    }

    public Map<String, Object> addSynonym(OpsRequests.SynonymBody body) {
        return applyWithValidation(() -> writeService.addSynonym(body.getTerm(), body.getTargetCode()));
    }

    public Map<String, Object> removeSynonym(String term) {
        return applyWithValidation(() -> writeService.removeSynonym(term));
    }

    public Map<String, Object> updateMapping(OpsRequests.MappingUpdateBody body) {
        return applyWithValidation(() -> writeService.updateInstanceMapping(body.getInstanceCode(),
                toMappingBody(body)));
    }

    public Map<String, Object> revert() {
        return applyWithValidation(writeService::revertLatest);
    }

    /** 手动热加载：不进事务不写审计。 */
    public Map<String, Object> manualReload() {
        opsLock.lock();
        try {
            reload();
            return Map.of("reloaded", Boolean.TRUE);
        } finally {
            opsLock.unlock();
        }
    }

    /** 实例列表（批量直读，含同义词/映射/保护标记）；classCode 为空返回全部。 */
    public List<Map<String, Object>> instances(String classCode) {
        return queryService.instances(classCode);
    }

    public List<Map<String, Object>> changes() {
        return writeService.recentChanges(RECENT_CHANGES_LIMIT);
    }

    public Map<String, Object> coverage() {
        return coverageScanner.scan();
    }

    // ------------------------------------------------------------ 编排

    private Map<String, Object> applyWithValidation(LongSupplier write) {
        opsLock.lock();
        try {
            BenchmarkRunner.OntologyCheck before = benchmarkRunner.runOntologyOnly();
            Long changesetId = write.getAsLong();
            try {
                reload();
            } catch (RuntimeException e) {
                log.error("变更 {} 已提交但热加载失败: {}", changesetId, e.getMessage(), e);
                throw new OpsRejectException(OpsError.RELOAD_FAILED,
                        "变更已保存（changeset=" + changesetId + "）但热加载失败: " + e.getMessage());
            }
            BenchmarkRunner.OntologyCheck after;
            try {
                after = benchmarkRunner.runOntologyOnly();
            } catch (RuntimeException e) {
                log.error("变更 {} 已提交但基准验证失败: {}", changesetId, e.getMessage(), e);
                throw new OpsRejectException(OpsError.RELOAD_FAILED,
                        "变更已保存（changeset=" + changesetId + "）但基准验证失败: " + e.getMessage());
            }
            return report(changesetId, before, after);
        } finally {
            opsLock.unlock();
        }
    }

    private void reload() {
        repository.reload();
        pipeline.rebuildRuntime();
    }

    private Map<String, Object> report(Long changesetId, BenchmarkRunner.OntologyCheck before,
            BenchmarkRunner.OntologyCheck after) {
        List<Integer> regressed = new ArrayList<>(after.failedQuestionNos());
        regressed.removeAll(before.failedQuestionNos());
        List<Integer> improved = new ArrayList<>(before.failedQuestionNos());
        improved.removeAll(after.failedQuestionNos());
        Map<String, Object> validation = new LinkedHashMap<>(8);
        validation.put("beforeAccuracy", before.accuracy());
        validation.put("afterAccuracy", after.accuracy());
        validation.put("beforeFailed", before.failedQuestionNos());
        validation.put("afterFailed", after.failedQuestionNos());
        validation.put("regressed", regressed);
        validation.put("improved", improved);
        Map<String, Object> result = new LinkedHashMap<>(4);
        result.put("changesetId", changesetId);
        result.put("applied", Boolean.TRUE);
        result.put("validation", validation);
        return result;
    }


    private OpsRequests.MappingBody toMappingBody(OpsRequests.MappingUpdateBody body) {
        OpsRequests.MappingBody mapping = new OpsRequests.MappingBody();
        mapping.setTable(body.getTable());
        mapping.setColumn(body.getColumn());
        mapping.setValueExpr(body.getValueExpr());
        return mapping;
    }
}
