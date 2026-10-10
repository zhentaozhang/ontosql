package com.ontoiq.sql;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SafeQueryExecutor 校验单测：白名单正反例（SELECT/WITH 放行、DML/DDL 拒绝、
 * 字符串字面量豁免、注释剥离、堆叠语句、空语句）。
 */
class SafeQueryExecutorTest {

    private SafeQueryExecutor executor() {
        // validate 不触达数据源，仅校验逻辑；JdbcTemplate 无数据源即可构造
        return new SafeQueryExecutor(new JdbcTemplate());
    }

    @Test
    void plainSelectIsAllowed() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言
        assertDoesNotThrow(() -> executor.validate("SELECT COUNT(*) FROM dim_patient"),
                "普通 SELECT 应放行");
    }

    @Test
    void withCteIsAllowed() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言
        assertDoesNotThrow(() -> executor.validate("WITH t AS (SELECT 1 AS n) SELECT n FROM t"),
                "WITH 开头的 CTE 查询应放行");
    }

    @Test
    void selectWithScalarReplaceFunctionIsAllowed() {
        SafeQueryExecutor executor = executor();
        assertDoesNotThrow(() -> executor.validate("SELECT REPLACE(name_cn, '甲', '乙') FROM dim_disease"),
                "SELECT 中合法的只读 REPLACE 函数应放行");
    }

    @Test
    void replaceIntoIsRejected() {
        SafeQueryExecutor executor = executor();
        assertThrows(IllegalArgumentException.class,
                () -> executor.validate("REPLACE INTO dim_disease (code) VALUES ('D01')"),
                "REPLACE INTO 应被拒绝");
    }

    @Test
    void dropTableIsRejected() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> executor.validate("DROP TABLE dim_patient"), "DROP 应被拒绝");
        // 断言
        assertTrue(ex.getMessage().contains("仅允许"), "错误信息应说明仅允许 SELECT: " + ex.getMessage());
    }

    @Test
    void deleteIsRejected() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言
        assertThrows(IllegalArgumentException.class, () -> executor.validate("DELETE FROM fact_visit"),
                "DELETE 应被拒绝");
    }

    @Test
    void updateLowercaseIsRejected() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言
        assertThrows(IllegalArgumentException.class,
                () -> executor.validate("update dim_patient set patient_name = 'x'"), "小写 update 应同样被拒绝");
    }

    @Test
    void stackedStatementIsRejected() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> executor.validate("SELECT 1; DROP TABLE dim_patient"), "堆叠语句应被拒绝");
        // 断言
        assertTrue(ex.getMessage().contains("禁止的关键字"), "堆叠注入应命中关键字规则: " + ex.getMessage());
    }

    @Test
    void keywordInsideStringLiteralIsAllowed() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言
        assertDoesNotThrow(() -> executor.validate("SELECT disease_name FROM fact_diagnosis"
                        + " WHERE disease_name = '删除前记录'"),
                "字符串字面量内的关键字词面不应误触发拒绝");
    }

    @Test
    void keywordInsideCommentIsStrippedBeforeCheck() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言
        assertDoesNotThrow(() -> executor.validate("SELECT 1 /* drop table if exists */ FROM dim_patient"),
                "块注释内的关键字先剥离再校验，不应拒绝");
    }

    @Test
    void lowercaseWithPrefixIsAllowed() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言
        assertDoesNotThrow(() -> executor.validate("with t as (select 1 as n) select n from t"),
                "小写 with 开头的 CTE 应同样放行（前缀检查大小写不敏感）");
    }

    @Test
    void blankSqlIsRejected() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言
        assertThrows(IllegalArgumentException.class, () -> executor.validate("   "),
                "空白 SQL 应被拒绝");
    }

    @Test
    void outfileDumpfileIsRejected() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言：INTO OUTFILE / DUMPFILE 属文件写入风险子句
        assertThrows(IllegalArgumentException.class,
                () -> executor.validate("SELECT * INTO OUTFILE '/tmp/leak.csv' FROM dim_patient"),
                "INTO OUTFILE 应被拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> executor.validate("SELECT 1 FROM dim_patient INTO DUMPFILE '/tmp/x'"),
                "INTO DUMPFILE 应被拒绝");
    }

    @Test
    void hashCommentForbiddenWordIsStripped() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言：# 注释内容先剥离，注释内词面不误触发；实际执行仍是单条 SELECT
        assertDoesNotThrow(() -> executor.validate("SELECT 1 # drop table dim_patient"),
                "# 注释内的关键字先剥离再校验，不应拒绝");
    }

    @Test
    void dashDashLineCommentForbiddenWordIsStripped() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言：-- 行注释内词面不误触发
        assertDoesNotThrow(() -> executor.validate("SELECT 1 -- drop table dim_patient\nFROM dim_patient"),
                "-- 注释内的关键字先剥离再校验，不应拒绝");
    }

    @Test
    void commentMarkersInsideStringAreKept() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言：字符串内的 -- 与 # 不算注释，整体保留且不误触发
        assertDoesNotThrow(() -> executor.validate("SELECT note FROM fact_order WHERE note = '临床--评估#备注'"),
                "字符串内的 -- / # 应原样保留，不应按注释剥离");
    }

    @Test
    void semicolonInsideStringIsAllowed() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言：字符串字面量内的分号不是语句分隔符
        assertDoesNotThrow(() -> executor.validate("SELECT 'a; b; c' FROM dim_patient"),
                "字符串内的分号不应触发堆叠检测");
    }

    @Test
    void multipleStatementsRejectedWithoutForbiddenKeyword() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言：两个合法 SELECT 堆叠，无 DML 关键字，仍应因多语句被拒绝
        assertThrows(IllegalArgumentException.class,
                () -> executor.validate("SELECT 1; SELECT 2"), "无 DML 的多语句堆叠也应被拒绝");
    }

    @Test
    void trailingSemicolonIsAllowed() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言：LLM 常输出结尾分号，视为完整单条语句放行
        assertDoesNotThrow(() -> executor.validate("SELECT COUNT(*) FROM dim_patient;"),
                "结尾单个分号应放行");
    }

    @Test
    void nonSelectStatementRejectedByAst() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言：SELECT 换行为其它语句形态（如 SHOW）应被 AST 结构校验拒绝
        assertThrows(IllegalArgumentException.class,
                () -> executor.validate("SHOW TABLES"), "非 SELECT 语句形态应被 AST 校验拒绝");
    }

    @Test
    void mysqlDialectSqlPassesAstGate() {
        // 准备
        SafeQueryExecutor executor = executor();
        // 执行 + 断言：DATE_SUB / INTERVAL / GROUP_CONCAT 等应用自身语法应通过 AST 校验
        assertDoesNotThrow(() -> executor.validate("SELECT disease_name, COUNT(*) c"
                        + " FROM fact_diagnosis"
                        + " WHERE visit_date >= DATE_SUB(CURDATE(), INTERVAL 30 DAY)"
                        + " GROUP BY disease_name ORDER BY c DESC LIMIT 500"),
                "DATE_SUB / INTERVAL 的 MySQL 方言应通过 AST 校验");
        assertDoesNotThrow(() -> executor.validate("SELECT CONCAT('[', GROUP_CONCAT(CONCAT(drug_name, ':', "
                        + "COUNT(*)) SEPARATOR ', '), ']') AS group_result FROM fact_medication"),
                "GROUP_CONCAT / SEPARATOR 方言应通过 AST 校验");
    }

    @Test
    void explainRejectsDangerousStatementsWithoutReachingDatabase() {
        SafeQueryExecutor executor = executor();
        java.util.List<java.util.List<String>> result = executor.explain("DROP TABLE dim_patient");
        org.junit.jupiter.api.Assertions.assertFalse(result.isEmpty(), "应返回错误结果表");
        org.junit.jupiter.api.Assertions.assertEquals("error", result.get(0).get(0), "首行首列必须标记为 error");
        org.junit.jupiter.api.Assertions.assertTrue(result.get(1).get(0).contains("仅允许"),
                "错误说明应指明仅允许 SELECT 语句");
    }
}
