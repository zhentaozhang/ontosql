package com.ontoiq.ontology;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 启动时全量加载 ont_* 表到内存 OntologyModel（类/实例/同义词/关系/属性/映射/规则）。
 * 库内无种子数据时得到空本体；DB 未就绪或加载失败时构造阶段降级为空模型，不阻断启动，
 * 运行期由 syncIfStale/reload 探针检测库端变更后自动补齐数据。
 */
@Component
public class OntologyRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OntologyRepository.class);

    private volatile OntologyModel model;
    private volatile long lastObservedChangeId = 0L;

    public OntologyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        try {
            this.model = load(jdbcTemplate);
            this.lastObservedChangeId = queryLatestChangeId();
        } catch (RuntimeException e) {
            log.warn("本体加载失败，降级为空模型，待运行期同步: {}", e.getMessage());
            this.model = new OntologyModel();
            this.lastObservedChangeId = 0L;
        }
    }

    @Autowired(required = false)
    private org.springframework.context.ApplicationEventPublisher eventPublisher;

    public OntologyModel getModel() {
        return model;
    }

    public long getModelVersion() {
        return lastObservedChangeId;
    }

    /**
     * 热加载：从库中重建模型并原子换引用（图谱/管线随后读到新数据）。
     * 内存侧「全有或全无」：候选模型载入成功后才换引用；若事件监听方重建运行时抛错，
     * 回退 model 与 version，避免出现仓储已换新而 Pipeline 仍旧的版本错位。
     */
    public synchronized OntologyModel reload() {
        OntologyModel fresh = load(jdbcTemplate);
        long version = queryLatestChangeId();
        OntologyModel previous = this.model;
        long previousVersion = this.lastObservedChangeId;
        this.model = fresh;
        this.lastObservedChangeId = version;
        try {
            if (eventPublisher != null) {
                eventPublisher.publishEvent(new OntologyModelReloadedEvent(fresh, version));
            }
        } catch (RuntimeException e) {
            this.model = previous;
            this.lastObservedChangeId = previousVersion;
            log.error("本体模型已载入但运行时重建失败，已回退内存引用以保持一致性: {}", e.getMessage(), e);
            throw e;
        }
        return this.model;
    }

    public long queryLatestChangeId() {
        try {
            Long maxId = jdbcTemplate.queryForObject("SELECT COALESCE(MAX(id), 0) FROM ont_change_log", Long.class);
            return maxId == null ? 0L : maxId;
        } catch (Exception e) {
            return 0L;
        }
    }

    /**
     * 多副本分布式重载探针：定期检查库内变更日志最大 ID 是否领先当前本地内存版本，
     * 发现滞后则自动拉齐最新知识，消除集群各 Pod 节点间知识脏读。
     */
    @org.springframework.scheduling.annotation.Scheduled(
            fixedDelayString = "${ontoiq.ontology.sync-interval-ms:5000}", initialDelay = 10000)
    public void syncIfStale() {
        try {
            long latest = queryLatestChangeId();
            if (latest > this.lastObservedChangeId) {
                log.info("检测到本体库版本更新 (本地: {}, 库端: {})，自动触发多节点内存重载同步", this.lastObservedChangeId, latest);
                reload();
            }
        } catch (Exception e) {
            log.debug("本体多节点版本同步探针检查跳过: {}", e.getMessage());
        }
    }

    private OntologyModel load(JdbcTemplate jdbc) {
        OntologyModel m = new OntologyModel();
        try {
            loadClasses(jdbc, m);
            loadInstances(jdbc, m);
            loadSynonyms(jdbc, m);
            loadRelations(jdbc, m);
            loadAttributes(jdbc, m);
            loadMappings(jdbc, m);
            loadRules(jdbc, m);
        } catch (DataAccessException e) {
            throw new IllegalStateException("本体元数据加载失败，请确认 ont_* 表已初始化: " + e.getMessage(), e);
        }
        return m;
    }

    private void loadClasses(JdbcTemplate jdbc, OntologyModel m) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, code, name_cn, parent_id, color, sort_no, remark FROM ont_class ORDER BY id");
        Map<Long, String> codeById = new HashMap<>(rows.size() * 2);
        for (Map<String, Object> row : rows) {
            codeById.put(asLong(row.get("id")), String.valueOf(row.get("code")));
        }
        for (Map<String, Object> row : rows) {
            Long parentId = asLong(row.get("parent_id"));
            m.addClass(String.valueOf(row.get("code")), String.valueOf(row.get("name_cn")),
                    parentId == null ? null : codeById.get(parentId),
                    row.get("color") == null ? null : String.valueOf(row.get("color")),
                    row.get("sort_no") == null ? Integer.valueOf(0)
                            : Integer.valueOf(((Number) row.get("sort_no")).intValue()),
                    row.get("remark") == null ? null : String.valueOf(row.get("remark")));
        }
    }

    private void loadInstances(JdbcTemplate jdbc, OntologyModel m) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT i.id, i.code, i.name_cn, i.remark, c.code AS class_code FROM ont_instance i"
                        + " JOIN ont_class c ON c.id = i.class_id ORDER BY i.id");
        for (Map<String, Object> row : rows) {
            m.addInstance(String.valueOf(row.get("code")), String.valueOf(row.get("class_code")),
                    String.valueOf(row.get("name_cn")),
                    row.get("remark") == null ? null : String.valueOf(row.get("remark")));
        }
    }

    private void loadSynonyms(JdbcTemplate jdbc, OntologyModel m) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT s.term, s.instance_id, s.class_id, ic.code AS instance_code, cc.code AS class_code"
                        + " FROM ont_synonym s"
                        + " LEFT JOIN ont_instance ic ON ic.id = s.instance_id"
                        + " LEFT JOIN ont_class cc ON cc.id = s.class_id ORDER BY s.id");
        for (Map<String, Object> row : rows) {
            m.addSynonym(String.valueOf(row.get("term")),
                    row.get("instance_code") == null ? null : String.valueOf(row.get("instance_code")),
                    row.get("class_code") == null ? null : String.valueOf(row.get("class_code")));
        }
    }

    private void loadRelations(JdbcTemplate jdbc, OntologyModel m) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT r.id, r.code, r.name_cn, r.cardinality, r.remark,"
                        + " dc.code AS domain_code, rc.code AS range_code FROM ont_relation r"
                        + " JOIN ont_class dc ON dc.id = r.domain_class_id"
                        + " JOIN ont_class rc ON rc.id = r.range_class_id ORDER BY r.id");
        for (Map<String, Object> row : rows) {
            m.addRelation(String.valueOf(row.get("code")), String.valueOf(row.get("name_cn")),
                    String.valueOf(row.get("domain_code")), String.valueOf(row.get("range_code")),
                    row.get("cardinality") == null ? null : String.valueOf(row.get("cardinality")),
                    row.get("remark") == null ? null : String.valueOf(row.get("remark")));
        }
    }

    private void loadAttributes(JdbcTemplate jdbc, OntologyModel m) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT a.id, a.code, a.name_cn, a.data_type, a.unit, a.value_low, a.value_high, a.remark,"
                        + " c.code AS class_code FROM ont_attribute a"
                        + " JOIN ont_class c ON c.id = a.class_id ORDER BY a.id");
        for (Map<String, Object> row : rows) {
            m.addAttribute(String.valueOf(row.get("class_code")), String.valueOf(row.get("code")),
                    String.valueOf(row.get("name_cn")), String.valueOf(row.get("data_type")),
                    row.get("unit") == null ? null : String.valueOf(row.get("unit")),
                    asDecimal(row.get("value_low")), asDecimal(row.get("value_high")),
                    row.get("remark") == null ? null : String.valueOf(row.get("remark")));
        }
    }

    private void loadMappings(JdbcTemplate jdbc, OntologyModel m) {
        // 先按 4 张引用表各查一次 id->code，内存解析 ref_code，避免逐行 N+1 查询
        Map<String, Map<Long, String>> codeById = new HashMap<>(4);
        codeById.put(OntologyModel.MAPPING_KIND_CLASS, idCodeMap(jdbc, "ont_class"));
        codeById.put(OntologyModel.MAPPING_KIND_RELATION, idCodeMap(jdbc, "ont_relation"));
        codeById.put(OntologyModel.MAPPING_KIND_ATTRIBUTE, idCodeMap(jdbc, "ont_attribute"));
        codeById.put(OntologyModel.MAPPING_KIND_INSTANCE, idCodeMap(jdbc, "ont_instance"));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT kind, ref_id, table_name, column_name, join_condition, value_expr FROM ont_mapping"
                        + " ORDER BY id");
        for (Map<String, Object> row : rows) {
            String kind = String.valueOf(row.get("kind"));
            String refCode = resolveRefCode(kind, asLong(row.get("ref_id")), codeById);
            if (refCode == null) {
                continue;
            }
            m.addMapping(kind, refCode,
                    row.get("table_name") == null ? null : String.valueOf(row.get("table_name")),
                    row.get("column_name") == null ? null : String.valueOf(row.get("column_name")),
                    row.get("join_condition") == null ? null : String.valueOf(row.get("join_condition")),
                    row.get("value_expr") == null ? null : String.valueOf(row.get("value_expr")));
        }
    }

    private Map<Long, String> idCodeMap(JdbcTemplate jdbc, String table) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, code FROM " + table);
        Map<Long, String> map = new HashMap<>(rows.size() * 2);
        for (Map<String, Object> row : rows) {
            map.put(asLong(row.get("id")), String.valueOf(row.get("code")));
        }
        return map;
    }

    private String resolveRefCode(String kind, Long refId, Map<String, Map<Long, String>> codeById) {
        if (refId == null) {
            return null;
        }
        Map<Long, String> map = codeById.get(kind);
        return map == null ? null : map.get(refId);
    }

    private void loadRules(JdbcTemplate jdbc, OntologyModel m) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT rule_code, rule_type, name_cn, config FROM ont_rule ORDER BY id");
        for (Map<String, Object> row : rows) {
            m.addRule(String.valueOf(row.get("rule_code")), String.valueOf(row.get("rule_type")),
                    String.valueOf(row.get("name_cn")), String.valueOf(row.get("config")));
        }
    }

    private Long asLong(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private BigDecimal asDecimal(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal) {
            return (BigDecimal) value;
        }
        return new BigDecimal(String.valueOf(value));
    }
}
