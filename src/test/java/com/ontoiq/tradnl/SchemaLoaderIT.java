package com.ontoiq.tradnl;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIf("com.ontoiq.testsupport.DbAvailability#reachable")
@SpringBootTest
@TestPropertySource(properties = {
        "ontoiq.security.users[0].username=admin",
        "ontoiq.security.users[0].password=ontoiq-demo",
        "ontoiq.security.users[0].roles[0]=ROLE_ADMIN",
        "ontoiq.llm.enabled=false"
})
@DisplayName("SchemaLoader 传统管线模式读取集成测试")
class SchemaLoaderIT {

    @Autowired
    private SchemaLoader schemaLoader;

    @Test
    @DisplayName("businessTables 包含固定 9 张业务表")
    void businessTables_ReturnsNineTables() {
        List<String> tables = schemaLoader.businessTables();
        assertEquals(9, tables.size(), "必须参与 9 张业务表");
        assertTrue(tables.contains("dim_patient"));
        assertTrue(tables.contains("fact_diagnosis"));
        assertTrue(tables.contains("fact_medication"));
    }

    @Test
    @DisplayName("loadDdl 真实执行 SHOW CREATE TABLE 并缓存拼接 DDL")
    void loadDdl_LoadsAndCachesDdl() {
        String ddl = schemaLoader.loadDdl();

        assertNotNull(ddl, "DDL 字符串不能为空");
        assertTrue(ddl.contains("CREATE TABLE `dim_patient`") || ddl.contains("CREATE TABLE dim_patient"));
        assertTrue(ddl.contains("CREATE TABLE `fact_diagnosis`") || ddl.contains("CREATE TABLE fact_diagnosis"));

        // 验证第二次调用走缓存
        String ddlCached = schemaLoader.loadDdl();
        assertEquals(ddl, ddlCached, "再次调用应返回一致的 DDL");
    }

    @Test
    @DisplayName("loadColumns 获取单表的列名清单")
    void loadColumns_ReturnsTableColumns() {
        List<String> cols = schemaLoader.loadColumns("dim_patient");

        assertNotNull(cols, "列名列表不能为空");
        assertFalse(cols.isEmpty(), "列名列表不应为空");
        assertTrue(cols.contains("patient_id"));
        assertTrue(cols.contains("patient_name"));
    }

    @Test
    @DisplayName("loadSchemaColumns 查询 information_schema 获取全部业务表的列名与中文注释")
    void loadSchemaColumns_ReturnsColumnsWithComments() {
        List<SchemaLinker.SchemaColumn> columns = schemaLoader.loadSchemaColumns();

        assertNotNull(columns, "全量模式列列表不能为空");
        assertFalse(columns.isEmpty(), "全量模式列列表不应为空");

        // 验证患者表和诊断表的列存在
        boolean foundPatientCol = columns.stream()
                .anyMatch(c -> "dim_patient".equals(c.tableName()) && "patient_id".equals(c.columnName()));
        boolean foundDiagnosisCol = columns.stream()
                .anyMatch(c -> "fact_diagnosis".equals(c.tableName()) && "disease_code".equals(c.columnName()));

        assertTrue(foundPatientCol, "应包含 dim_patient.patient_id");
        assertTrue(foundDiagnosisCol, "应包含 fact_diagnosis.disease_code");
    }
}
