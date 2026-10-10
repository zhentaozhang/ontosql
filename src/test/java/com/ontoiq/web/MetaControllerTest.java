package com.ontoiq.web;

import com.ontoiq.config.LlmProperties;
import com.ontoiq.llm.LlmCache;
import com.ontoiq.llm.LlmClient;
import com.ontoiq.metrics.OntoIqMetrics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("MetaController 元数据与配置状态单测")
class MetaControllerTest {

    @Test
    @DisplayName("llmStatus 返回状态信息且绝对不暴露真实 api-key")
    void llmStatus_NeverExposesApiKey() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LlmProperties props = new LlmProperties();
        props.setEnabled(true);
        props.setModel("deepseek-flash");
        props.setBaseUrl("https://api.deepseek.com/v1");
        props.setApiKey("sk-secret-confidential-key"); // 敏感密钥

        LlmCache cache = mock(LlmCache.class);
        when(cache.count()).thenReturn(3);

        LlmClient client = mock(LlmClient.class);
        when(client.getLastMode()).thenReturn("llm");

        MetaController controller = new MetaController(jdbc, props, cache, client, new OntoIqMetrics(null));
        Map<String, Object> status = controller.llmStatus();

        assertNotNull(status);
        assertEquals(true, status.get("enabled"));
        assertEquals("deepseek-flash", status.get("model"));
        assertEquals("https://api.deepseek.com/v1", status.get("baseUrl"));
        assertEquals(3, status.get("cacheEntries"));
        assertEquals("llm", status.get("lastMode"));

        // 核心安全红线：绝不能包含 key 或 apiKey 字段
        assertFalse(status.containsKey("apiKey"), "绝对不能暴露 apiKey 字段");
        assertFalse(status.containsKey("api-key"), "绝对不能暴露 api-key 字段");
        assertFalse(status.containsValue("sk-secret-confidential-key"), "绝对不能暴露密钥值");
    }

    @Test
    @DisplayName("clearCache 调用缓存清空并返回清除行数")
    void clearCache_CallsLlmCacheClear() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LlmProperties props = new LlmProperties();
        LlmCache cache = mock(LlmCache.class);
        LlmClient client = mock(LlmClient.class);

        when(cache.clear()).thenReturn(5);

        MetaController controller = new MetaController(jdbc, props, cache, client, new OntoIqMetrics(null));
        Map<String, Object> resp = controller.clearCache();

        assertEquals(5, resp.get("cleared"));
        verify(cache).clear();
    }

    @Test
    @DisplayName("costSummary 正确基于 Token 聚合统计折算成本与节省率")
    void costSummary_CalculatesAccuratePriceAndSavings() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LlmProperties props = new LlmProperties();
        LlmCache cache = mock(LlmCache.class);
        LlmClient client = mock(LlmClient.class);

        // 100k prompt tokens (0.1元) + 10k completion tokens (0.02元) = 0.12元
        when(cache.costStats()).thenReturn(new LlmCache.CostStats(36, 100000, 10000, 110000));

        // 本体执行计数与传统缓存查询数无关：模拟本体管线执行 3 次
        OntoIqMetrics metrics = new OntoIqMetrics(null);
        metrics.recordOntologyQuery();
        metrics.recordOntologyQuery();
        metrics.recordOntologyQuery();

        MetaController controller = new MetaController(jdbc, props, cache, client, metrics);
        Map<String, Object> summary = controller.costSummary();

        assertNotNull(summary);
        @SuppressWarnings("unchecked")
        Map<String, Object> trad = (Map<String, Object>) summary.get("traditional");
        @SuppressWarnings("unchecked")
        Map<String, Object> ont = (Map<String, Object>) summary.get("ontology");

        assertEquals(36L, trad.get("cachedQueries"));
        assertEquals(100000L, trad.get("promptTokens"));
        assertEquals(10000L, trad.get("completionTokens"));
        assertEquals(110000L, trad.get("totalTokens"));
        assertEquals(0.12, trad.get("estimatedCostCny"));

        assertEquals((long) metrics.ontologyQueryCount(), ont.get("cachedQueries"));
        assertEquals(3L, ont.get("cachedQueries"));
        assertEquals(0L, ont.get("totalTokens"));
        assertEquals(0.0, ont.get("estimatedCostCny"));

        // 节省额 = 传统成本 - 本体成本(0)；节省率 = 节省额/传统成本（totalTokens>0）
        double traditionalCost = 0.12;
        double savingsCny = traditionalCost - 0.0;
        long savingsPct = 110000 > 0 ? Math.round(savingsCny / traditionalCost * 100) : 0L;
        assertEquals(savingsCny, summary.get("costSavingsCny"));
        assertEquals(savingsPct + "%", summary.get("costSavingsPercent"));
        assertTrue(String.valueOf(summary.get("pricingStandard")).contains("DeepSeek V3"));
    }
}
