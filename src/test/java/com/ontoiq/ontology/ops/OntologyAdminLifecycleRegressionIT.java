package com.ontoiq.ontology.ops;

import com.ontoiq.ontology.OntologyPipeline;
import com.ontoiq.support.PipelineResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;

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
@DisplayName("本体运维全生命周期与热重载回归集成测试")
class OntologyAdminLifecycleRegressionIT {

    @Autowired
    private OntologyAdminService adminService;

    @Autowired
    private OntologyPipeline pipeline;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("未收录同义词 -> 运维添加 -> 热重载生效 -> 再次查询命中患者 -> 回退恢复基线")
    void lifecycle_AddSynonym_HotReload_QuerySucceeds_AndRevert() {
        String testTerm = "降糖神药";
        String targetCode = "D_METFORMIN";
        String testQuestion = "使用降糖神药治疗的患者有多少人？";

        // 清理脏数据（防御性）
        jdbcTemplate.update("DELETE FROM ont_synonym WHERE term = ?", testTerm);
        adminService.manualReload();

        // 1. 初始状态：未配置同义词，执行查询
        PipelineResult beforeResult = pipeline.answer(testQuestion);
        boolean beforeHasMetformin = beforeResult.getSql() != null && beforeResult.getSql().contains(targetCode);
        assertFalse(beforeHasMetformin, "初始状态下未收录同义词，SQL 绝不应包含 D_METFORMIN");

        try {
            // 2. 运维添加同义词：触发 before 校验 -> 写入 -> 热重载 -> after 校验 -> 审计落库
            OpsRequests.SynonymBody body = new OpsRequests.SynonymBody();
            body.setTerm(testTerm);
            body.setTargetCode(targetCode);
            Map<String, Object> addResult = adminService.addSynonym(body);

            assertNotNull(addResult, "运维添加结果不能为空");
            assertEquals(Boolean.TRUE, addResult.get("applied"), "变更必须成功应用");
            Long changesetId = ((Number) addResult.get("changesetId")).longValue();
            assertTrue(changesetId > 0, "变更集 ID 必须为正整数");

            // 3. 校验数据库持久化与审计记录
            Integer synonymCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM ont_synonym WHERE term = ?", Integer.class, testTerm);
            assertEquals(1, synonymCount, "同义词必须已持久化写入 ont_synonym");

            Integer auditCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM ont_change_log WHERE changeset_id = ? AND target_code = ?",
                    Integer.class, changesetId, testTerm);
            assertEquals(1, auditCount, "审计日志中必须记录对应变更");

            // 4. 热重载生效验证：无需重启服务，相同问题立即识别新同义词
            PipelineResult afterResult = pipeline.answer(testQuestion);
            assertNotNull(afterResult.getSql(), "热重载后应生成有效 SQL");
            assertTrue(afterResult.getSql().contains(targetCode),
                    "热重载后 SQL 必须包含二甲双胍编码 " + targetCode);
            assertTrue(afterResult.getSql().contains("fact_prescription"),
                    "热重载后 SQL 必须关联处方表 fact_prescription");

            assertNotNull(afterResult.getResult(), "查询结果集不能为 null");
            assertFalse(afterResult.getResult().getRows().isEmpty(), "查询结果行集不能为空");
            String countVal = afterResult.getResult().getRows().get(0).get(0);
            assertNotNull(countVal, "必须返回计数值");
            assertEquals("666", countVal, "二甲双胍用药患者数与种子数据（666）严格一致");

            // 5. 变更回退验证：一键 revert
            Map<String, Object> revertResult = adminService.revert();
            assertNotNull(revertResult, "回退结果不能为空");
            assertEquals(Boolean.TRUE, revertResult.get("applied"), "回退必须成功应用");

            Integer countAfterRevert = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM ont_synonym WHERE term = ?", Integer.class, testTerm);
            assertEquals(0, countAfterRevert, "回退后同义词必须已从库中撤销");

            // 6. 回退后热重载生效验证：查询再次退化，不再命中 D_METFORMIN
            PipelineResult revertedResult = pipeline.answer(testQuestion);
            boolean revertedHasMetformin = revertedResult.getSql() != null && revertedResult.getSql().contains(targetCode);
            assertFalse(revertedHasMetformin, "回退后重新查询，SQL 绝不应再包含 " + targetCode);

        } finally {
            // 防御性清理
            jdbcTemplate.update("DELETE FROM ont_synonym WHERE term = ?", testTerm);
            adminService.manualReload();
        }
    }
}
