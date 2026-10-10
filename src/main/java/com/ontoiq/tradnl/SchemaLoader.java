package com.ontoiq.tradnl;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 传统管线第一步：读取业务表真实 DDL（SHOW CREATE TABLE），进程内缓存。
 * DDL 既是给 LLM 的提示词素材，也是后续列名匹配的数据源。
 *
 */
@Component
public class SchemaLoader {

    /** 参与问答的业务表（传统侧无本体知识，只有这 9 张物理表） */
    private static final List<String> BUSINESS_TABLES = List.of(
            "dim_patient", "dim_department", "dim_disease", "dim_drug", "dim_lab_test",
            "fact_visit", "fact_diagnosis", "fact_lab_result", "fact_medication");

    private final JdbcTemplate jdbcTemplate;

    /** DDL 缓存（表结构运行期不变） */
    private volatile String cachedDdl;

    /** 表列元数据缓存（表结构运行期不变） */
    private volatile List<SchemaLinker.SchemaColumn> cachedColumns;

    private final java.util.Map<String, String> tableDdlCache = new java.util.concurrent.ConcurrentHashMap<>();

    public SchemaLoader(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<String> businessTables() {
        return BUSINESS_TABLES;
    }

    /** 拼接全部业务表的 SHOW CREATE TABLE 输出（懒加载、只拼一次） */
    public String loadDdl() {
        String result = cachedDdl;
        if (result != null) {
            return result;
        }
        synchronized (this) {
            if (cachedDdl != null) {
                return cachedDdl;
            }
            StringBuilder sb = new StringBuilder(8192);
            for (String table : BUSINESS_TABLES) {
                String ddl = tableDdlCache.computeIfAbsent(table, t -> {
                    String createSql = jdbcTemplate.queryForObject(
                            "SHOW CREATE TABLE " + t, (rs, rowNum) -> rs.getString(2));
                    return "-- 表 " + t + '\n' + createSql + ";\n\n";
                });
                sb.append(ddl);
            }
            cachedDdl = sb.toString();
            return cachedDdl;
        }
    }

    /**
     * 获取指定表的 SHOW CREATE TABLE 语句（用于 Prompt 动态剪枝）。
     * 若指定表集合为空或无有效业务表，则平滑降级为全量业务表 DDL。
     */
    public String loadDdl(java.util.Collection<String> tables) {
        if (tables == null || tables.isEmpty()) {
            return loadDdl();
        }
        StringBuilder sb = new StringBuilder(4096);
        for (String table : tables) {
            if (BUSINESS_TABLES.contains(table)) {
                String ddl = tableDdlCache.computeIfAbsent(table, t -> {
                    String createSql = jdbcTemplate.queryForObject(
                            "SHOW CREATE TABLE " + t, (rs, rowNum) -> rs.getString(2));
                    return "-- 表 " + t + '\n' + createSql + ";\n\n";
                });
                sb.append(ddl);
            }
        }
        return sb.length() > 0 ? sb.toString() : loadDdl();
    }

    /** 每张表的列名清单（列名匹配用） */
    public List<String> loadColumns(String table) {
        return jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns"
                        + " WHERE table_schema = DATABASE() AND table_name = ? ORDER BY ordinal_position",
                String.class, table);
    }

    /** 全部业务表的列名 + 中文注释（列名匹配数据源，双检锁内存缓存） */
    public List<SchemaLinker.SchemaColumn> loadSchemaColumns() {
        List<SchemaLinker.SchemaColumn> result = cachedColumns;
        if (result != null) {
            return result;
        }
        synchronized (this) {
            if (cachedColumns != null) {
                return cachedColumns;
            }
            String placeholders = String.join(",", java.util.Collections.nCopies(BUSINESS_TABLES.size(), "?"));
            cachedColumns = jdbcTemplate.query(
                    "SELECT table_name, column_name, column_comment FROM information_schema.columns"
                            + " WHERE table_schema = DATABASE() AND table_name IN (" + placeholders + ")"
                            + " ORDER BY table_name, ordinal_position",
                    (rs, rowNum) -> new SchemaLinker.SchemaColumn(rs.getString(1), rs.getString(2), rs.getString(3)),
                    BUSINESS_TABLES.toArray());
            return cachedColumns;
        }
    }
}
