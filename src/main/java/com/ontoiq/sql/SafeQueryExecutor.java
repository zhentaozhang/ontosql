package com.ontoiq.sql;

import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.util.TablesNamesFinder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 唯一 SQL 执行入口（本体与传统两侧共用）：
 * 剥离注释后必须为单条 SELECT/WITH 语句；queryTimeout 10s；maxRows 500（501 判定截断）。
 * 五层防线：
 * 1. MySQL 特殊可执行注释拦截 (禁止 /*! ... 星斜杠)
 * 2. 注释剥离（含 # 与字符串感知）后交付执行，消除校验与执行差异
 * 3. 关键字黑名单过滤
 * 4. 字符串外裸分号扫描（防堆叠注入）
 * 5. JSqlParser AST 只读结构校验 + 访问表名强制白名单（仅允许 9 张受信业务分析表）
 */
@Component
public class SafeQueryExecutor {

    private static final Logger log = LoggerFactory.getLogger(SafeQueryExecutor.class);

    private static final int MAX_ROWS = 500;
    private static final int TIMEOUT_SECONDS = 10;
    private static final int PREVIEW_LENGTH = 30;

    /** 受信任允许执行查询的业务分析表白名单（严禁查询 llm_cache、ont_*、users、information_schema 等内部系统表） */
    public static final Set<String> ALLOWED_TABLES = Set.of(
            "dim_patient", "dim_department", "dim_disease", "dim_drug", "dim_lab_test",
            "fact_visit", "fact_diagnosis", "fact_lab_result", "fact_medication"
    );

    /** 语句中不允许出现的关键字（大小写不敏感，字符串外匹配；保留 MySQL 只读函数 replace 避免误杀） */
    private static final Pattern FORBIDDEN = Pattern.compile(
            "\\b(insert|update|delete|drop|create|alter|truncate|grant|revoke|call|lock|unlock|load|handler|merge|rename|set|into|outfile|dumpfile)\\b",
            Pattern.CASE_INSENSITIVE);

    /** 禁止在只读查询中调用的敏感函数（耗时函数、元数据/系统探测函数、锁函数）或系统变量 */
    private static final Pattern FORBIDDEN_FUNCTIONS_OR_VARS = Pattern.compile(
            "\\b(sleep|benchmark|get_lock|release_lock|version|user|current_user|session_user|system_user|database|schema)\\s*\\(|@@",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern STRING_LITERAL = Pattern.compile("'([^']|'')*'");

    private final DataSource dataSource;
    private final com.ontoiq.metrics.OntoIqMetrics metrics;

    public SafeQueryExecutor(JdbcTemplate jdbcTemplate) {
        this(jdbcTemplate, null);
    }

    @Autowired
    public SafeQueryExecutor(JdbcTemplate jdbcTemplate, com.ontoiq.metrics.OntoIqMetrics metrics) {
        this.dataSource = jdbcTemplate.getDataSource();
        this.metrics = metrics;
    }

    /** 校验：返回清洗并验证后的合法单条 SELECT/WITH 语句，供后续统一执行。 */
    public String validate(String sql) {
        if (sql == null || sql.isBlank()) {
            recordInterception("empty_sql");
            throw new IllegalArgumentException("SQL 为空");
        }
        if (sql.contains("/*!")) {
            recordInterception("executable_comment");
            throw new IllegalArgumentException("检测到被禁止的 MySQL 特殊可执行注释 (/*! ... */)");
        }
        String clean = stripComments(sql);
        clean = clean.trim();
        // 允许结尾单个分号（LLM 常追加），其余位置出现分号视为堆叠
        if (clean.endsWith(";")) {
            clean = clean.substring(0, clean.length() - 1).trim();
        }
        String lower = clean.toLowerCase(Locale.ROOT);
        if (!(lower.startsWith("select") || lower.startsWith("with"))) {
            recordInterception("non_select_prefix");
            throw new IllegalArgumentException("仅允许 SELECT 查询语句，已拒绝执行: "
                    + clean.substring(0, Math.min(PREVIEW_LENGTH, clean.length())));
        }
        String noStrings = stripStringLiterals(lower);
        if (FORBIDDEN.matcher(noStrings).find()) {
            recordInterception("forbidden_keyword");
            throw new IllegalArgumentException("检测到被禁止的关键字，仅允许只读 SELECT 查询");
        }
        if (FORBIDDEN_FUNCTIONS_OR_VARS.matcher(noStrings).find()) {
            recordInterception("forbidden_function_or_var");
            throw new IllegalArgumentException("SQL 包含被禁止的系统函数或环境变量调用");
        }
        if (noStrings.indexOf(';') >= 0) {
            recordInterception("stacked_queries");
            throw new IllegalArgumentException("检测到多条语句，仅允许单条 SELECT 查询");
        }
        validateAstAndTables(clean);
        return clean;
    }

    private void recordInterception(String reason) {
        if (metrics != null) {
            metrics.recordSafeQueryInterception(reason);
        }
    }

    /** AST 结构校验与表名白名单检查：必须解析为 Select，且所有引用表均在白名单内。 */
    private void validateAstAndTables(String sql) {
        net.sf.jsqlparser.statement.Statement st;
        try {
            String astSql = normalizeEscapesForParser(sql);
            st = CCJSqlParserUtil.parse(astSql);
        } catch (JSQLParserException | RuntimeException e) {
            log.warn("SQL 未能通过 AST 结构校验: {}", e.getMessage());
            recordInterception("non_readonly_ast");
            throw new IllegalArgumentException("SQL 无法识别为只读查询，已拒绝执行");
        }
        if (!(st instanceof Select select)) {
            recordInterception("non_readonly_ast");
            throw new IllegalArgumentException("SQL 无法识别为只读查询，已拒绝执行");
        }

        // 提取并校验物理表访问范围
        validateTableAccess(select);
    }

    private void validateTableAccess(Select select) {
        TablesNamesFinder finder = new TablesNamesFinder();
        List<String> tables = finder.getTableList((net.sf.jsqlparser.statement.Statement) select);
        if (tables == null || tables.isEmpty()) {
            return;
        }

        Set<String> localCteNames = new HashSet<>();
        if (select.getWithItemsList() != null) {
            for (var withItem : select.getWithItemsList()) {
                if (withItem.getAlias() != null && withItem.getAlias().getName() != null) {
                    localCteNames.add(withItem.getAlias().getName().toLowerCase(Locale.ROOT));
                }
            }
        }

        for (String rawTable : tables) {
            String tableName = rawTable.replaceAll("[`\"\\[\\]]", "").trim().toLowerCase(Locale.ROOT);
            int dotIdx = tableName.lastIndexOf('.');
            if (dotIdx >= 0) {
                String schemaPart = tableName.substring(0, dotIdx);
                String tablePart = tableName.substring(dotIdx + 1);
                // 仅允许当前业务库 schema "ontoiq"，严禁跨库访问 (如 otherdb.dim_patient)
                if (!"ontoiq".equalsIgnoreCase(schemaPart)) {
                    recordInterception("cross_schema_table");
                    throw new IllegalArgumentException("禁止跨数据库/Schema访问: " + rawTable + "，仅允许访问当前业务库");
                }
                tableName = tablePart;
            }
            if (localCteNames.contains(tableName)) {
                continue;
            }
            if (!ALLOWED_TABLES.contains(tableName)) {
                recordInterception("unauthorized_table");
                throw new IllegalArgumentException("禁止访问非业务数据表: " + rawTable + "，仅允许查询受信业务分析表");
            }
        }
    }

    /** 将 MySQL 方言中的 \' 转换为标准 ANSI SQL 的 ''，供 JSqlParser 正常构建 AST */
    static String normalizeEscapesForParser(String sql) {
        StringBuilder sb = new StringBuilder(sql.length());
        boolean inSingleQuote = false;
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (inSingleQuote) {
                if (c == '\\' && i + 1 < n) {
                    char next = sql.charAt(i + 1);
                    if (next == '\'') {
                        sb.append("''");
                        i += 2;
                        continue;
                    }
                    sb.append(c).append(next);
                    i += 2;
                    continue;
                }
                if (c == '\'') {
                    if (i + 1 < n && sql.charAt(i + 1) == '\'') {
                        sb.append("''");
                        i += 2;
                        continue;
                    }
                    inSingleQuote = false;
                }
                sb.append(c);
                i++;
                continue;
            }
            if (c == '\'') {
                inSingleQuote = true;
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    /** 执行并返回结果表；语法/执行错误返回 error 而非抛出（管线要把错误展示给观众） */
    public ResultTable execute(String sql) {
        String cleanSql;
        try {
            cleanSql = validate(sql);
        } catch (IllegalArgumentException e) {
            return ResultTable.failure(e.getMessage());
        }
        long start = System.nanoTime();
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.setMaxRows(MAX_ROWS + 1);
            stmt.setQueryTimeout(TIMEOUT_SECONDS);
            try (ResultSet rs = stmt.executeQuery(cleanSql)) {
                return readTable(rs, start);
            }
        } catch (SQLException e) {
            log.warn("SQL 执行失败: {}", e.getMessage());
            return failedTable("SQL 执行失败: " + e.getMessage(), start);
        } catch (RuntimeException e) {
            log.error("SQL 执行基础设施异常", e);
            return failedTable("SQL 执行失败: " + e.getMessage(), start);
        }
    }

    private ResultTable readTable(ResultSet rs, long start) throws SQLException {
        ResultTable table = new ResultTable();
        ResultSetMetaData meta = rs.getMetaData();
        int colCount = meta.getColumnCount();
        for (int i = 1; i <= colCount; i++) {
            table.getColumns().add(meta.getColumnLabel(i));
        }
        int count = 0;
        while (rs.next()) {
            if (count < MAX_ROWS) {
                List<String> row = new ArrayList<>(colCount);
                for (int i = 1; i <= colCount; i++) {
                    Object v = rs.getObject(i);
                    row.add(v == null ? null : String.valueOf(v));
                }
                table.getRows().add(row);
            }
            count++;
        }
        table.setRowCount(count);
        table.setTruncated(count > MAX_ROWS);
        table.setElapsedMs((System.nanoTime() - start) / 1_000_000);
        return table;
    }

    private ResultTable failedTable(String message, long start) {
        ResultTable t = ResultTable.failure(message);
        t.setElapsedMs((System.nanoTime() - start) / 1_000_000);
        return t;
    }

    /** EXPLAIN 结果（供 QueryVerifier），错误时返回单行 error 表 */
    public List<List<String>> explain(String sql) {
        String cleanSql;
        try {
            cleanSql = validate(sql);
        } catch (IllegalArgumentException e) {
            log.warn("EXPLAIN 校验未通过: {}", e.getMessage());
            List<List<String>> rows = new ArrayList<>();
            rows.add(List.of("error"));
            rows.add(List.of(e.getMessage()));
            return rows;
        }
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.setQueryTimeout(TIMEOUT_SECONDS);
            try (ResultSet rs = stmt.executeQuery("EXPLAIN " + cleanSql)) {
                return readRows(rs);
            }
        } catch (SQLException | RuntimeException e) {
            log.warn("EXPLAIN 失败: {}", e.getMessage());
            List<List<String>> rows = new ArrayList<>();
            rows.add(List.of("error"));
            rows.add(List.of(String.valueOf(e.getMessage())));
            return rows;
        }
    }

    private List<List<String>> readRows(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int colCount = meta.getColumnCount();
        List<List<String>> rows = new ArrayList<>();
        List<String> cols = new ArrayList<>(colCount);
        for (int i = 1; i <= colCount; i++) {
            cols.add(meta.getColumnLabel(i));
        }
        rows.add(cols);
        while (rs.next()) {
            List<String> row = new ArrayList<>(colCount);
            for (int i = 1; i <= colCount; i++) {
                Object v = rs.getObject(i);
                row.add(v == null ? "" : String.valueOf(v));
            }
            rows.add(row);
        }
        return rows;
    }

    /** 标量查询便捷方法（linter 证据查询、benchmark 比对用），失败返回 null */
    public String scalar(String sql) {
        ResultTable t = execute(sql);
        if (t.getError() != null || t.getRows().isEmpty() || t.getRows().get(0).isEmpty()) {
            return null;
        }
        return t.getRows().get(0).get(0);
    }

    /** 去掉 -- / # 行注释与块注释；单/双引号字符串内容原样保留（串内的 -- # 不算注释，支持反斜杠转义）。 */
    static String stripComments(String sql) {
        StringBuilder sb = new StringBuilder(sql.length());
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (inSingleQuote) {
                sb.append(c);
                if (c == '\\' && i + 1 < n) {
                    sb.append(sql.charAt(i + 1));
                    i += 2;
                    continue;
                }
                if (c == '\'') {
                    if (i + 1 < n && sql.charAt(i + 1) == '\'') {
                        sb.append('\'');
                        i += 2;
                        continue;
                    }
                    inSingleQuote = false;
                }
                i++;
                continue;
            }
            if (inDoubleQuote) {
                sb.append(c);
                if (c == '\\' && i + 1 < n) {
                    sb.append(sql.charAt(i + 1));
                    i += 2;
                    continue;
                }
                if (c == '"') {
                    if (i + 1 < n && sql.charAt(i + 1) == '"') {
                        sb.append('"');
                        i += 2;
                        continue;
                    }
                    inDoubleQuote = false;
                }
                i++;
                continue;
            }
            if (c == '\'') {
                inSingleQuote = true;
                sb.append(c);
                i++;
                continue;
            }
            if (c == '"') {
                inDoubleQuote = true;
                sb.append(c);
                i++;
                continue;
            }
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-'
                    && (i + 2 >= n || Character.isWhitespace(sql.charAt(i + 2)))) {
                i = skipToEndOfLine(sql, i);
                sb.append('\n');
                continue;
            }
            if (c == '#') {
                i = skipToEndOfLine(sql, i);
                sb.append('\n');
                continue;
            }
            if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                if (end >= 0) {
                    sb.append(' ');
                    i = end + 2;
                } else {
                    i = n;
                }
                continue;
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    private static int skipToEndOfLine(String sql, int i) {
        int n = sql.length();
        while (i < n && sql.charAt(i) != '\n') {
            i++;
        }
        return i;
    }

    /** 把单引号与双引号字符串字面量（含转义）替换为等长空白，避免字符串内容误触发关键字匹配 */
    static String stripStringLiterals(String sql) {
        StringBuilder sb = new StringBuilder(sql.length());
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (inSingleQuote) {
                if (c == '\\' && i + 1 < n) {
                    sb.append("  ");
                    i += 2;
                    continue;
                }
                if (c == '\'') {
                    if (i + 1 < n && sql.charAt(i + 1) == '\'') {
                        sb.append("  ");
                        i += 2;
                        continue;
                    }
                    inSingleQuote = false;
                    sb.append(' ');
                    i++;
                    continue;
                }
                sb.append(' ');
                i++;
                continue;
            }
            if (inDoubleQuote) {
                if (c == '\\' && i + 1 < n) {
                    sb.append("  ");
                    i += 2;
                    continue;
                }
                if (c == '"') {
                    if (i + 1 < n && sql.charAt(i + 1) == '"') {
                        sb.append("  ");
                        i += 2;
                        continue;
                    }
                    inDoubleQuote = false;
                    sb.append(' ');
                    i++;
                    continue;
                }
                sb.append(' ');
                i++;
                continue;
            }
            if (c == '\'') {
                inSingleQuote = true;
                sb.append(' ');
                i++;
                continue;
            }
            if (c == '"') {
                inDoubleQuote = true;
                sb.append(' ');
                i++;
                continue;
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }
}
