package com.ontoiq.risk;

import com.ontoiq.support.Evidence;
import com.ontoiq.support.RiskFinding;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SQL 风险同义词证据查询服务：
 * 负责对 LIKE 词执行真实数据库抽样比对，量化漏配实测数据。
 */
@Service
public class SynonymEvidenceService {

    private static final Logger log = LoggerFactory.getLogger(SynonymEvidenceService.class);
    private static final int EVIDENCE_VARIANT_LIMIT = 5;

    private final JdbcTemplate jdbcTemplate;

    public SynonymEvidenceService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 对该 LIKE 词跑真实证据查询，量化漏配
     */
    public Optional<RiskFinding> findSynonymEvidence(String nameColumn, String codeColumn, String term) {
        if (jdbcTemplate == null) {
            return Optional.empty();
        }
        String table = tableOf(nameColumn);
        if (table == null) {
            return Optional.empty();
        }
        try {
            String likePattern = "%" + term + "%";
            Long matched = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM " + table + " WHERE " + nameColumn + " LIKE ?",
                    Long.class, likePattern);
            List<Map<String, Object>> dominant = jdbcTemplate.queryForList(
                    "SELECT " + codeColumn + " AS code, COUNT(*) AS cnt FROM " + table
                            + " WHERE " + codeColumn + " IN (SELECT " + codeColumn + " FROM " + table
                            + " WHERE " + nameColumn + " LIKE ?) GROUP BY " + codeColumn + " ORDER BY cnt DESC LIMIT 1",
                    likePattern);
            if (dominant.isEmpty()) {
                return Optional.empty();
            }
            String code = String.valueOf(dominant.get(0).get("code"));
            Long fullCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM " + table + " WHERE " + codeColumn + " = ?", Long.class, code);
            Integer variantCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(DISTINCT " + nameColumn + ") FROM " + table + " WHERE " + codeColumn + " = ?",
                    Integer.class, code);
            List<Map<String, Object>> variants = jdbcTemplate.queryForList(
                    "SELECT " + nameColumn + " AS name, COUNT(*) AS cnt FROM " + table
                            + " WHERE " + codeColumn + " = ? GROUP BY " + nameColumn
                            + " ORDER BY cnt DESC LIMIT " + EVIDENCE_VARIANT_LIMIT, code);

            StringBuilder variantText = new StringBuilder(64);
            for (Map<String, Object> v : variants) {
                if (!variantText.isEmpty()) {
                    variantText.append(" / ");
                }
                variantText.append(v.get("name")).append(" ").append(v.get("cnt"));
            }
            long matchedCount = matched == null ? 0L : matched;
            long total = fullCount == null ? 0L : fullCount;
            long miss = Math.max(0, total - matchedCount);
            String safeCode = code.replace("'", "''");
            String evidenceSql = "SELECT " + nameColumn + ", COUNT(*) FROM " + table
                    + " WHERE " + codeColumn + " = '" + safeCode + "' GROUP BY " + nameColumn;
            return Optional.of(new RiskFinding("SYNONYM_EVIDENCE", "high", "同义词漏配（实测）",
                    String.format("LIKE '%%%s%%' 实测命中 %d 行；该实体按标准码 %s 全量 %d 行，"
                            + "存在 %d 种写法，漏配 %d 行（%.0f%%）",
                            term, matchedCount, code, total,
                            variantCount == null ? 0 : variantCount, miss,
                            total == 0 ? 0 : miss * 100.0 / total),
                    List.of(new Evidence(evidenceSql, variantText.toString()))));
        } catch (RuntimeException e) {
            log.warn("同义词证据查询失败: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /** name 列 -> 所属表 */
    public static String tableOf(String nameColumn) {
        switch (nameColumn) {
            case "disease_name":
                return "fact_diagnosis";
            case "drug_name":
                return "fact_medication";
            case "test_name":
                return "fact_lab_result";
            default:
                return null;
        }
    }
}
