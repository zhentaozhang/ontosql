package com.ontoiq.sql;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIf("com.ontoiq.testsupport.DbAvailability#reachable")
@SpringBootTest
@TestPropertySource(properties = {
        "ontoiq.security.users[0].username=admin",
        "ontoiq.security.users[0].password=ontoiq-demo",
        "ontoiq.security.users[0].roles[0]=ROLE_ADMIN",
        "ontoiq.llm.enabled=false"
})
@DisplayName("SafeQueryExecutor 真实数据库交互与防线集成测试")
class SafeQueryExecutorIT {

    @Autowired
    private SafeQueryExecutor safeQueryExecutor;

    @Test
    @DisplayName("普通合法 SELECT 查询正常执行并返回列与行")
    void execute_PlainSelect_ReturnsResultTable() {
        ResultTable table = safeQueryExecutor.execute("SELECT patient_id, patient_name, gender FROM dim_patient LIMIT 5");

        assertNull(table.getError(), "查询不应有错误");
        assertEquals(3, table.getColumns().size(), "列数应为 3");
        assertEquals(5, table.getRowCount(), "返回行数应为 5");
        assertFalse(Boolean.TRUE.equals(table.getTruncated()), "行数未超 500 不应截断");
        assertTrue(table.getElapsedMs() >= 0, "耗时统计应非负");
    }

    @Test
    @DisplayName("查询结果超过 500 行时正确截断并标记 truncated=true")
    void execute_WhenRowsExceed500_TruncatesResult() {
        // fact_diagnosis 表预置 60,000 条数据，无 LIMIT 查询必然触发截断
        ResultTable table = safeQueryExecutor.execute("SELECT id, disease_code FROM fact_diagnosis");

        assertNull(table.getError(), "大结果集查询正常执行不报错");
        assertTrue(Boolean.TRUE.equals(table.getTruncated()), "超过 500 行必须标记 truncated=true");
        assertEquals(500, table.getRows().size(), "结果集保留行数上限为 500");
        assertTrue(table.getRowCount() > 500, "总计行数应超过 500");
    }

    @Test
    @DisplayName("非只读 DML/DDL 语句在执行前被安全防线拦截并返回错误表")
    void execute_ForbiddenSql_ReturnsFailureTable() {
        ResultTable dropTable = safeQueryExecutor.execute("DROP TABLE dim_patient");
        assertNotNull(dropTable.getError(), "DROP 操作必须返回错误");
        assertTrue(dropTable.getError().contains("仅允许"), "错误说明: " + dropTable.getError());

        ResultTable updateTable = safeQueryExecutor.execute("UPDATE dim_patient SET patient_name = 'hacker'");
        assertNotNull(updateTable.getError(), "UPDATE 操作必须返回错误");
    }

    @Test
    @DisplayName("EXPLAIN 语句在真实 MySQL 下解析出执行计划")
    void explain_ValidSql_ReturnsExecutionPlan() {
        List<List<String>> plan = safeQueryExecutor.explain("SELECT COUNT(*) FROM dim_patient");

        assertNotNull(plan, "执行计划不能为空");
        assertTrue(plan.size() >= 2, "执行计划应至少包含表头与一行数据");
        assertEquals("id", plan.get(0).get(0), "第一列通常为 id");
    }

    @Test
    @DisplayName("scalar 标量方法正确获取单行单列值")
    void scalar_ValidQuery_ReturnsScalarValue() {
        String count = safeQueryExecutor.scalar("SELECT COUNT(*) FROM dim_patient");

        assertNotNull(count, "标量结果不应为空");
        assertTrue(Integer.parseInt(count) > 0, "患者总数应大于 0");
    }
}
