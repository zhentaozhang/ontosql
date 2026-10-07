package com.ontoiq.ontology.ops;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIf("com.ontoiq.testsupport.DbAvailability#reachable")
@SpringBootTest
@TestPropertySource(properties = {
        "ontoiq.security.users[0].username=admin",
        "ontoiq.security.users[0].password=ontoiq-demo",
        "ontoiq.security.users[0].roles[0]=ROLE_ADMIN",
        "ontoiq.llm.enabled=false"
})
@DisplayName("本体运维真实事务回滚与审计落库集成测试")
class OntologyWriteServiceTransactionIT {

    @Autowired
    private OntologyWriteService writeService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("创建实例过程中 Mapping 校验失败时触发事务完全回滚，Instance 与 Synonym 不残留")
    void createInstance_WhenMappingInvalid_RollsBackCompletely() {
        String testCode = "D_TX_ROLLBACK_TEST";
        String testSynonym = "回滚测试同义词";

        // 构造非法 Mapping：表名不在 9 张业务表白名单内
        OpsRequests.MappingBody invalidMapping = new OpsRequests.MappingBody();
        invalidMapping.setTable("invalid_not_exist_table");
        invalidMapping.setColumn("col");
        invalidMapping.setValueExpr("{t}.col = '1'");

        // 执行并断言抛出异常
        assertThrows(OpsRejectException.class, () -> writeService.createInstance(
                "CLS_DRUG", testCode, "事务回滚药品", "备注",
                List.of(testSynonym), invalidMapping
        ));

        // 验证数据库：由于事务回滚，记录数必须为 0
        Integer instanceCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ont_instance WHERE code = ?", Integer.class, testCode);
        Integer synonymCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ont_synonym WHERE term = ?", Integer.class, testSynonym);

        assertEquals(0, instanceCount, "实例记录必须在事务回滚后彻底撤销");
        assertEquals(0, synonymCount, "同义词记录必须在事务回滚后彻底撤销");
    }

    @Test
    @DisplayName("成功创建实例时数据与审计日志原子写入")
    void createInstance_WhenValid_PersistsDataAndAudit() {
        String testCode = "D_TX_SUCCESS_TEST";
        String testSynonym = "成功测试同义词";

        // 清理历史可能残留的测试数据
        jdbcTemplate.update("DELETE FROM ont_mapping WHERE ref_id IN (SELECT id FROM ont_instance WHERE code = ?)", testCode);
        jdbcTemplate.update("DELETE FROM ont_synonym WHERE term = ?", testSynonym);
        jdbcTemplate.update("DELETE FROM ont_instance WHERE code = ?", testCode);

        OpsRequests.MappingBody validMapping = new OpsRequests.MappingBody();
        validMapping.setTable("fact_medication");
        validMapping.setColumn("drug_code");
        validMapping.setValueExpr("{t}.drug_code = '" + testCode + "'");

        Long changesetId = writeService.createInstance(
                "CLS_DRUG", testCode, "成功测试药品", "测试备注",
                List.of(testSynonym), validMapping
        );

        assertNotNull(changesetId, "应成功返回变更集编号");

        Integer instanceCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ont_instance WHERE code = ?", Integer.class, testCode);
        Integer synonymCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ont_synonym WHERE term = ?", Integer.class, testSynonym);
        Integer auditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ont_change_log WHERE changeset_id = ?", Integer.class, changesetId);

        assertEquals(1, instanceCount, "实例应成功写入");
        assertEquals(1, synonymCount, "同义词应成功写入");
        assertTrue(auditCount >= 3, "变更集应包含 instance, synonym, mapping 至少 3 条审计日志");

        // 清理测试数据
        writeService.deleteInstance(testCode);
    }
}
