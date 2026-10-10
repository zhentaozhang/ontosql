package com.ontoiq.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SqlExtractor 单元测试：围栏剥离、前缀文字、多语句截取、无 SELECT。
 *
 */
class SqlExtractorTest {

    @Test
    void testExtractFromFencedSql() {
        String content = "好的，以下是查询该问题的 SQL：\n\n```sql\nSELECT COUNT(*) FROM dim_patient;\n```";
        String sql = SqlExtractor.extract(content);
        assertEquals("SELECT COUNT(*) FROM dim_patient", sql, "应剥离围栏与前后缀文字");
    }

    @Test
    void testExtractBareSql() {
        String sql = SqlExtractor.extract("SELECT 1");
        assertEquals("SELECT 1", sql, "无围栏时直接返回语句");
    }

    @Test
    void testExtractWithProsePrefix() {
        String content = "分析如下：\nSELECT patient_id FROM dim_patient WHERE patient_id > 100;\n希望对你有帮助。";
        String sql = SqlExtractor.extract(content);
        assertEquals("SELECT patient_id FROM dim_patient WHERE patient_id > 100", sql,
                "应截取首个 SELECT 语句并去掉尾分号");
    }

    @Test
    void testExtractWithStatement() {
        String content = "```sql\nWITH t AS (SELECT 1 AS n)\nSELECT * FROM t\n```";
        String sql = SqlExtractor.extract(content);
        assertTrue(sql != null && sql.startsWith("WITH"), "WITH 开头的语句也应被抽取: " + sql);
    }

    @Test
    void testExtractWithSemicolonInsideLiteral() {
        String content = "SELECT * FROM dim_patient WHERE note = 'hello;world';";
        String sql = SqlExtractor.extract(content);
        assertEquals("SELECT * FROM dim_patient WHERE note = 'hello;world'", sql,
                "字面量内的分号不应导致语句提前截断");
    }

    @Test
    void testExtractWithEscapedQuotesAndComments() {
        String content = "```sql\n-- comment with ; semicolon\nSELECT * FROM dim_patient WHERE note = 'it\\'s;fine';\n```";
        String sql = SqlExtractor.extract(content);
        assertEquals("SELECT * FROM dim_patient WHERE note = 'it\\'s;fine'", sql,
                "注释中的分号不应误判为语句终止，转义单引号内的分号不应导致语句提前截断");
    }

    @Test
    void testExtractWithHashComment() {
        String content = "# 这是注释包含 ; 号\nSELECT * FROM dim_patient # 行尾注释;\nWHERE patient_id = 1;";
        String sql = SqlExtractor.extract(content);
        assertEquals("SELECT * FROM dim_patient # 行尾注释;\nWHERE patient_id = 1", sql,
                "# 注释中的分号不应误切语句");
    }

    @Test
    void testExtractNoSelectReturnsNull() {
        assertNull(SqlExtractor.extract("抱歉，我无法回答该问题。"), "无 SELECT 时应返回 null");
        assertNull(SqlExtractor.extract(null), "空输入应返回 null");
        assertNull(SqlExtractor.extract("   "), "纯空白应返回 null");
    }
}
