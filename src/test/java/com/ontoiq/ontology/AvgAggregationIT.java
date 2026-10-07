package com.ontoiq.ontology;

import com.ontoiq.support.PipelineResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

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
@DisplayName("平均年龄等聚集意图扩展端到端集成测试")
class AvgAggregationIT {

    @Autowired
    private OntologyPipeline ontologyPipeline;

    @Test
    @DisplayName("验证全人群平均年龄问数及真实 SQL 查询执行")
    void avgAge_AllPatients_ExecutesSuccessfully() {
        PipelineResult result = ontologyPipeline.answer("患者的平均年龄是多少？");

        assertNotNull(result, "管线返回结果不能为空");
        assertEquals("ok", result.getSqlStatus(), "SQL 生成状态应为 ok");
        assertNotNull(result.getSql(), "生成的 SQL 不能为空");
        assertTrue(result.getSql().contains("ROUND(AVG(TIMESTAMPDIFF(YEAR, p.birth_date, CURDATE())), 1) AS avg_age"),
                "生成的 SQL 必须包含年龄均值推导表达式: " + result.getSql());

        assertNotNull(result.getResult(), "执行结果表不能为空");
        assertNotNull(result.getResult().getRows(), "结果行集不能为空");
        assertFalse(result.getResult().getRows().isEmpty(), "应返回至少 1 行结果");

        String avgAgeStr = result.getResult().getRows().get(0).get(0);
        assertNotNull(avgAgeStr, "平均年龄数值不能为 null");
        double avgAge = Double.parseDouble(avgAgeStr);
        assertTrue(avgAge > 0 && avgAge < 120, "平均年龄应为合理的人类年龄区间 (0, 120)，实际为: " + avgAge);
    }

    @Test
    @DisplayName("验证特定疾病队列（2型糖尿病）平均年龄问数及真实 SQL 查询执行")
    void avgAge_CohortPatients_ExecutesSuccessfully() {
        PipelineResult result = ontologyPipeline.answer("2型糖尿病患者的平均年龄是多少？");

        assertNotNull(result, "管线返回结果不能为空");
        assertEquals("ok", result.getSqlStatus(), "SQL 生成状态应为 ok");
        assertNotNull(result.getSql(), "生成的 SQL 不能为空");
        assertTrue(result.getSql().contains("EXISTS (SELECT 1 FROM fact_diagnosis t0"),
                "生成的 SQL 必须包含 2型糖尿病队列过滤 EXISTS 约束: " + result.getSql());

        assertNotNull(result.getResult(), "执行结果表不能为空");
        assertNotNull(result.getResult().getRows(), "结果行集不能为空");
        assertFalse(result.getResult().getRows().isEmpty(), "应返回至少 1 行结果");

        String avgAgeStr = result.getResult().getRows().get(0).get(0);
        assertNotNull(avgAgeStr, "平均年龄数值不能为 null");
        double avgAge = Double.parseDouble(avgAgeStr);
        assertTrue(avgAge > 0 && avgAge < 120, "2型糖尿病平均年龄应为合理的人类年龄区间 (0, 120)，实际为: " + avgAge);
    }

    @Test
    @DisplayName("验证本体真正超纲问题（患者的平均身高）保持诚实拒答")
    void avgHeight_OutOfScope_RejectsGracefully() {
        PipelineResult result = ontologyPipeline.answer("患者的平均身高是多少？");

        assertNotNull(result, "管线返回结果不能为空");
        assertEquals("none", result.getSqlStatus(), "超纲问题 sqlStatus 必须为 none");
        assertNull(result.getSql(), "超纲问题不得产生 SQL");
        assertEquals("error", result.getSteps().get(3).getStatus(), "路径规划阶段必须标红错误并给出原因说明");
        assertNotNull(result.getSteps().get(3).getSummary(), "必须带可解释的超纲说明");
        assertTrue(result.getSteps().get(3).getSummary().contains("均值"), "可解释错误必须提示均值前提条件");
    }
}
