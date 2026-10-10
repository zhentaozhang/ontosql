package com.ontoiq;

import com.ontoiq.testsupport.MySqlContainerBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@TestPropertySource(properties = {
        "ontoiq.security.users[0].username=admin",
        "ontoiq.security.users[0].password=ontoiq-demo",
        "ontoiq.security.users[0].roles[0]=ROLE_ADMIN",
        "ontoiq.llm.enabled=false"
})
@DisplayName("数据库表结构与基准种子数据完备性集成测试")
class DatabaseMigrationIT extends MySqlContainerBase {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("验证业务维度表与事实表 9 张表全部存在")
    void businessTablesExist() {
        List<String> expectedBusinessTables = List.of(
                "dim_patient", "dim_department", "dim_disease", "dim_drug", "dim_lab_test",
                "fact_visit", "fact_diagnosis", "fact_lab_result", "fact_medication"
        );

        for (String table : expectedBusinessTables) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?",
                    Integer.class, table);
            assertEquals(1, count, "业务表必须存在: " + table);
        }
    }

    @Test
    @DisplayName("验证本体元数据表与变更日志表 8 张表全部存在")
    void ontologyTablesExist() {
        List<String> expectedOntologyTables = List.of(
                "ont_class", "ont_instance", "ont_synonym", "ont_relation",
                "ont_attribute", "ont_mapping", "ont_rule", "ont_change_log"
        );

        for (String table : expectedOntologyTables) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?",
                    Integer.class, table);
            assertEquals(1, count, "本体表必须存在: " + table);
        }
    }

    @Test
    @DisplayName("验证预置数据行数符合确定性基准规模")
    void benchmarkDataRowCounts() {
        Integer patientCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM dim_patient", Integer.class);
        Integer classCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ont_class", Integer.class);
        Integer ruleCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ont_rule", Integer.class);

        assertTrue(patientCount != null && patientCount >= 1000, "患者基准数据必须充足");
        assertTrue(classCount != null && classCount >= 8, "本体概念类必须初始化");
        assertTrue(ruleCount != null && ruleCount >= 3, "核心推理规则必须初始化");
    }

    @Test
    @DisplayName("验证事实表与就诊记录的患者外键严格一致（0孤岛/0错位）")
    void factVisitPatientConsistency() {
        Integer diagMismatch = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM fact_diagnosis d JOIN fact_visit v ON d.visit_id = v.visit_id WHERE d.patient_id != v.patient_id",
                Integer.class);
        Integer labMismatch = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM fact_lab_result l JOIN fact_visit v ON l.visit_id = v.visit_id WHERE l.patient_id != v.patient_id",
                Integer.class);
        Integer medMismatch = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM fact_medication m JOIN fact_visit v ON m.visit_id = v.visit_id WHERE m.patient_id != v.patient_id",
                Integer.class);

        assertEquals(0, diagMismatch, "诊断事实的 visit_id 必须属于同一患者");
        assertEquals(0, labMismatch, "检验事实的 visit_id 必须属于同一患者");
        assertEquals(0, medMismatch, "用药事实的 visit_id 必须属于同一患者");
    }
}
