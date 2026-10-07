package com.ontoiq.benchmark;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;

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
@DisplayName("36 题基准自动化端到端冒烟集成测试")
class BenchmarkRunnerSmokeIT {

    @Autowired
    private BenchmarkRunner benchmarkRunner;

    @Test
    @DisplayName("端到端执行 36 题基准测试且本体准确率达到 90% 门禁阈值")
    void runBenchmark_AccuracyMeetsQualityGate() {
        // forceMock=true：使用确定性 Mock 生成器，秒级完成测试，不消耗 DeepSeek 额度
        Map<String, Object> summary = benchmarkRunner.run(true);

        assertNotNull(summary, "基准测试摘要不能为空");
        assertNotNull(summary.get("runId"), "应成功持久化并返回 runId");

        Number ontologyAccuracy = (Number) summary.get("ontologyAccuracy");
        assertNotNull(ontologyAccuracy, "本体侧准确率不能为空");
        assertTrue(ontologyAccuracy.intValue() >= 90,
                "本体侧问数准确率必须达到门禁基线 (>=90%)，实际为: " + ontologyAccuracy + "%");

        // 验证可正常查询最新运行结果
        Map<String, Object> latest = benchmarkRunner.latest();
        assertNotNull(latest, "latest() 应返回最新一次运行");
    }
}
