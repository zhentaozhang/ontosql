package com.ontoiq.benchmark;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ontoiq.ontology.OntologyPipeline;
import com.ontoiq.sql.SafeQueryExecutor;
import com.ontoiq.support.PipelineResult;
import com.ontoiq.tradnl.TraditionalPipeline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基准运行器：逐题运行两条管线，golden SQL 与被测 SQL 同跑、标量精确比对。
 * 时间相对题不存固定答案，每次运行实时计算，天然免疫时间漂移。
 * 结果落库 benchmark_run / benchmark_item。
 *
 */
@Service
public class BenchmarkRunner {

    private static final Logger log = LoggerFactory.getLogger(BenchmarkRunner.class);

    private static final String QUESTIONS_LOCATION = "benchmark/questions.json";

    private final OntologyPipeline ontologyPipeline;
    private final TraditionalPipeline traditionalPipeline;
    private final SafeQueryExecutor safeQueryExecutor;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    /** 基准题目（classpath JSON） */
    public record Question(Integer questionNo, String category, String question, String goldenSql) {
    }

    /** 单题运行明细 */
    public record ItemResult(Integer questionNo, String category, String question, String goldenCount,
                             String ontologySql, String ontologyCount, boolean ontologyOk,
                             String traditionalSql, String traditionalCount, boolean traditionalOk) {
    }

    private final List<Question> cachedQuestions;
    private final Map<Integer, String> goldenScalarCache = new ConcurrentHashMap<>();
    private TransactionTemplate transactionTemplate;

    public BenchmarkRunner(OntologyPipeline ontologyPipeline, TraditionalPipeline traditionalPipeline,
                           SafeQueryExecutor safeQueryExecutor, JdbcTemplate jdbcTemplate,
                           ObjectMapper objectMapper) {
        this(ontologyPipeline, traditionalPipeline, safeQueryExecutor, jdbcTemplate, objectMapper, null);
    }

    @Autowired
    public BenchmarkRunner(OntologyPipeline ontologyPipeline, TraditionalPipeline traditionalPipeline,
                           SafeQueryExecutor safeQueryExecutor, JdbcTemplate jdbcTemplate,
                           ObjectMapper objectMapper,
                           @Autowired(required = false) TransactionTemplate transactionTemplate) {
        this.ontologyPipeline = ontologyPipeline;
        this.traditionalPipeline = traditionalPipeline;
        this.safeQueryExecutor = safeQueryExecutor;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
        this.cachedQuestions = readQuestionsFromClasspath();
    }

    public void setTransactionTemplate(TransactionTemplate transactionTemplate) {
        this.transactionTemplate = transactionTemplate;
    }

    private List<Question> readQuestionsFromClasspath() {
        try (InputStream in = new ClassPathResource(QUESTIONS_LOCATION).getInputStream()) {
            return Collections.unmodifiableList(objectMapper.readValue(in, new TypeReference<List<Question>>() {
            }));
        } catch (Exception e) {
            throw new IllegalStateException("读取基准题库失败: " + e.getMessage(), e);
        }
    }

    public List<Question> loadQuestions() {
        return cachedQuestions;
    }

    /** 读取或计算黄金 SQL 标量（业务表为只读演示库，标量结果恒定，缓存避免重复全表扫描） */
    public String goldenScalar(Question q) {
        String cached = goldenScalarCache.get(q.questionNo());
        if (cached != null) {
            return cached;
        }
        String val = safeQueryExecutor.scalar(q.goldenSql());
        if (val != null) {
            goldenScalarCache.put(q.questionNo(), val);
        }
        return val;
    }

    /** 运行基准；forceMock=true 传统侧强制 Mock（秒级完成） */
    public Map<String, Object> run(boolean forceMock) {
        List<Question> questions = loadQuestions();
        List<ItemResult> items = new ArrayList<>(questions.size());
        long ontologyElapsed = 0L;
        long traditionalElapsed = 0L;

        for (Question q : questions) {
            PipelineResult ontology = ontologyPipeline.answer(q.question());
            PipelineResult traditional = traditionalPipeline.answer(q.question(), forceMock);
            ontologyElapsed += ontology.getTotalElapsedMs() == null ? 0L : ontology.getTotalElapsedMs();
            traditionalElapsed += traditional.getTotalElapsedMs() == null ? 0L : traditional.getTotalElapsedMs();

            String golden = goldenScalar(q);
            String ontologyCount = scalarOf(ontology);
            String traditionalCount = scalarOf(traditional);
            items.add(new ItemResult(q.questionNo(), q.category(), q.question(), golden,
                    ontology.getSql(), ontologyCount, sameScalar(golden, ontologyCount),
                    traditional.getSql(), traditionalCount, sameScalar(golden, traditionalCount)));
        }

        long ontologyCorrect = items.stream().filter(ItemResult::ontologyOk).count();
        long traditionalCorrect = items.stream().filter(ItemResult::traditionalOk).count();
        Map<String, Object> summary = buildSummary(null, forceMock ? "mock" : "llm", items,
                ontologyCorrect, traditionalCorrect, ontologyElapsed, traditionalElapsed);
        Long runId = persist(summary, items);
        summary.put("runId", runId);
        return summary;
    }

    /** 仅本体侧校验结果（运维变更验证用，不落库）。 */
    public record OntologyCheck(Integer accuracy, List<Integer> failedQuestionNos) {
    }

    /** 36 题仅跑本体管线，与 golden 标量比对；不写 benchmark_run。 */
    public OntologyCheck runOntologyOnly() {
        List<Question> questions = loadQuestions();
        List<Integer> failed = new ArrayList<>(questions.size());
        for (Question q : questions) {
            PipelineResult ontology = ontologyPipeline.answer(q.question());
            String golden = goldenScalar(q);
            String actual = scalarOf(ontology);
            if (!sameScalar(golden, actual)) {
                failed.add(q.questionNo());
            }
        }
        double rate = (questions.size() - failed.size()) * 100.0 / questions.size();
        int accuracy = Long.valueOf(Math.round(rate)).intValue();
        return new OntologyCheck(Integer.valueOf(accuracy), failed);
    }

    /** 从管线结果取首行首列标量 */
    private String scalarOf(PipelineResult result) {
        if (result == null || result.getResult() == null || result.getResult().getError() != null
                || result.getResult().getRows() == null || result.getResult().getRows().isEmpty()
                || result.getResult().getRows().get(0).isEmpty()) {
            return null;
        }
        return result.getResult().getRows().get(0).get(0);
    }

    /** 标量比对：数值按值比较（BigDecimal.compareTo），否则字符串精确比对 */
    private boolean sameScalar(String golden, String actual) {
        if (golden == null || actual == null) {
            return false;
        }
        try {
            return new BigDecimal(golden.trim()).compareTo(new BigDecimal(actual.trim())) == 0;
        } catch (NumberFormatException e) {
            return golden.trim().equals(actual.trim());
        }
    }

    private Map<String, Object> buildSummary(Long runId, String runMode, List<ItemResult> items,
                                             long ontologyCorrect, long traditionalCorrect,
                                             long ontologyElapsed, long traditionalElapsed) {
        int total = items.size();
        Map<String, Long> ontologyByCategory = new LinkedHashMap<>(8);
        Map<String, Long> traditionalByCategory = new LinkedHashMap<>(8);
        Map<String, Long> totalByCategory = new LinkedHashMap<>(8);
        for (ItemResult item : items) {
            totalByCategory.merge(item.category(), 1L, Long::sum);
            if (item.ontologyOk()) {
                ontologyByCategory.merge(item.category(), 1L, Long::sum);
            }
            if (item.traditionalOk()) {
                traditionalByCategory.merge(item.category(), 1L, Long::sum);
            }
        }
        List<Map<String, Object>> categoryStats = new ArrayList<>(totalByCategory.size());
        for (Map.Entry<String, Long> e : totalByCategory.entrySet()) {
            Map<String, Object> stat = new LinkedHashMap<>(8);
            stat.put("category", e.getKey());
            stat.put("ontologyAccuracy", percent(ontologyByCategory.getOrDefault(e.getKey(), 0L), e.getValue()));
            stat.put("traditionalAccuracy", percent(traditionalByCategory.getOrDefault(e.getKey(), 0L), e.getValue()));
            categoryStats.add(stat);
        }

        Map<String, Object> summary = new LinkedHashMap<>(16);
        if (runId != null) {
            summary.put("runId", runId);
        }
        summary.put("runMode", runMode);
        summary.put("totalCount", total);
        summary.put("ontologyCorrect", ontologyCorrect);
        summary.put("traditionalCorrect", traditionalCorrect);
        summary.put("ontologyAccuracy", percent(ontologyCorrect, total));
        summary.put("traditionalAccuracy", percent(traditionalCorrect, total));
        summary.put("ontologyElapsedMs", ontologyElapsed);
        summary.put("traditionalElapsedMs", traditionalElapsed);
        summary.put("categoryStats", categoryStats);
        summary.put("items", itemMaps(items));
        return summary;
    }

    private List<Map<String, Object>> itemMaps(List<ItemResult> items) {
        List<Map<String, Object>> list = new ArrayList<>(items.size());
        for (ItemResult item : items) {
            Map<String, Object> m = new LinkedHashMap<>(16);
            m.put("questionNo", item.questionNo());
            m.put("category", item.category());
            m.put("question", item.question());
            m.put("goldenCount", item.goldenCount());
            m.put("ontologySql", item.ontologySql());
            m.put("ontologyCount", item.ontologyCount());
            m.put("ontologyOk", item.ontologyOk());
            m.put("traditionalSql", item.traditionalSql());
            m.put("traditionalCount", item.traditionalCount());
            m.put("traditionalOk", item.traditionalOk());
            list.add(m);
        }
        return list;
    }

    private long percent(long part, long total) {
        if (total == 0) {
            return 0;
        }
        return Math.round(part * 100.0 / total);
    }

    /** 落库并返回 run_id（通过编程式事务保证汇总与全部明细原子写入，避免同类内部调用失效） */
    public Long persist(Map<String, Object> summary, List<ItemResult> items) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(status -> doPersist(summary, items));
        }
        return doPersist(summary, items);
    }

    private Long doPersist(Map<String, Object> summary, List<ItemResult> items) {
        String runMode = String.valueOf(summary.get("runMode"));
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO benchmark_run (run_mode, total_count, ontology_correct, traditional_correct,"
                            + " ontology_elapsed_ms, traditional_elapsed_ms) VALUES (?, ?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, runMode);
            ps.setObject(2, summary.get("totalCount"));
            ps.setObject(3, summary.get("ontologyCorrect"));
            ps.setObject(4, summary.get("traditionalCorrect"));
            ps.setObject(5, summary.get("ontologyElapsedMs"));
            ps.setObject(6, summary.get("traditionalElapsedMs"));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        Long runId = key != null ? key.longValue() : jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM benchmark_run WHERE run_mode = ?", Long.class, runMode);

        String itemSql = "INSERT INTO benchmark_item (run_id, question_no, category, question, golden_count,"
                + " ontology_sql, ontology_count, ontology_ok, traditional_sql, traditional_count,"
                + " traditional_ok) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        jdbcTemplate.batchUpdate(itemSql, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                ItemResult item = items.get(i);
                ps.setLong(1, runId);
                ps.setInt(2, item.questionNo());
                ps.setString(3, item.category());
                ps.setString(4, item.question());
                ps.setString(5, item.goldenCount());
                ps.setString(6, item.ontologySql());
                ps.setString(7, item.ontologyCount());
                ps.setInt(8, item.ontologyOk() ? 1 : 0);
                ps.setString(9, item.traditionalSql());
                ps.setString(10, item.traditionalCount());
                ps.setInt(11, item.traditionalOk() ? 1 : 0);
            }

            @Override
            public int getBatchSize() {
                return items.size();
            }
        });
        return runId;
    }

    /** 查询最近一次运行（无则 null，若明细条数与总数不一致则标记 incomplete） */
    public Map<String, Object> latest() {
        List<Map<String, Object>> runs = jdbcTemplate.queryForList(
                "SELECT id, run_mode, total_count, ontology_correct, traditional_correct,"
                        + " ontology_elapsed_ms, traditional_elapsed_ms FROM benchmark_run"
                        + " ORDER BY id DESC LIMIT 1");
        if (runs.isEmpty()) {
            return null;
        }
        Map<String, Object> run = runs.get(0);
        Long runId = ((Number) run.get("id")).longValue();
        int expectedTotal = ((Number) run.get("total_count")).intValue();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT question_no, category, question, golden_count, ontology_sql, ontology_count,"
                        + " ontology_ok, traditional_sql, traditional_count, traditional_ok"
                        + " FROM benchmark_item WHERE run_id = ? ORDER BY question_no", runId);
        List<ItemResult> items = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            items.add(new ItemResult(
                    ((Number) row.get("question_no")).intValue(),
                    String.valueOf(row.get("category")),
                    String.valueOf(row.get("question")),
                    (String) row.get("golden_count"),
                    (String) row.get("ontology_sql"),
                    (String) row.get("ontology_count"),
                    ((Number) row.get("ontology_ok")).intValue() == 1,
                    (String) row.get("traditional_sql"),
                    (String) row.get("traditional_count"),
                    ((Number) row.get("traditional_ok")).intValue() == 1));
        }
        long ontologyCorrect = items.stream().filter(ItemResult::ontologyOk).count();
        long traditionalCorrect = items.stream().filter(ItemResult::traditionalOk).count();
        Map<String, Object> summary = buildSummary(runId, String.valueOf(run.get("run_mode")), items,
                ontologyCorrect, traditionalCorrect,
                ((Number) run.get("ontology_elapsed_ms")).longValue(),
                ((Number) run.get("traditional_elapsed_ms")).longValue());
        if (items.size() != expectedTotal) {
            log.warn("基准运行 runId={} 明细条数不匹配: 期望 {} 条，实际 {} 条，已标记为不完整结果",
                    runId, expectedTotal, items.size());
            summary.put("incomplete", true);
        }
        log.info("读取最近基准 runId={}, 本体 {}/{}, 传统 {}/{}", runId, ontologyCorrect, items.size(),
                traditionalCorrect, items.size());
        return summary;
    }
}
