package com.ontoiq.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@DisplayName("OntoIQ 指标埋点组件单元测试")
class OntoIqMetricsTest {

    private MeterRegistry registry;
    private OntoIqMetrics metrics;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        metrics = new OntoIqMetrics(registry);
    }

    @Test
    @DisplayName("管线执行耗时 Timer 能够正确记录指标")
    void recordQueryDuration_RecordsTimer() {
        metrics.recordQueryDuration("ontology", "ok", 15_000_000L);
        metrics.recordQueryDuration("traditional", "error", 25_000_000L);

        assertNotNull(registry.find("ontoiq_query_duration_seconds")
                .tag("engine", "ontology").tag("status", "ok").timer());
        assertEquals(1, registry.find("ontoiq_query_duration_seconds")
                .tag("engine", "ontology").tag("status", "ok").timer().count());

        assertNotNull(registry.find("ontoiq_query_duration_seconds")
                .tag("engine", "traditional").tag("status", "error").timer());
        assertEquals(1, registry.find("ontoiq_query_duration_seconds")
                .tag("engine", "traditional").tag("status", "error").timer().count());
    }

    @Test
    @DisplayName("LLM Token 消耗 Counter 能够正确累加")
    void recordLlmTokens_IncrementsCounters() {
        metrics.recordLlmTokens(120, 30);
        metrics.recordLlmTokens(80, 20);

        assertEquals(200.0, registry.find("ontoiq_llm_tokens_total")
                .tag("type", "prompt").counter().count());
        assertEquals(50.0, registry.find("ontoiq_llm_tokens_total")
                .tag("type", "completion").counter().count());
    }

    @Test
    @DisplayName("安全拦截 Counter 能够正确记录各种原因")
    void recordSafeQueryInterception_IncrementsCounter() {
        metrics.recordSafeQueryInterception("forbidden_keyword");
        metrics.recordSafeQueryInterception("forbidden_keyword");
        metrics.recordSafeQueryInterception("stacked_queries");

        assertEquals(2.0, registry.find("ontoiq_safe_query_interceptions_total")
                .tag("reason", "forbidden_keyword").counter().count());
        assertEquals(1.0, registry.find("ontoiq_safe_query_interceptions_total")
                .tag("reason", "stacked_queries").counter().count());
    }

    @Test
    @DisplayName("双级缓存命中 Counter 能够区分 L1 和 L2")
    void recordCacheHit_IncrementsLevelCounters() {
        metrics.recordCacheHit("l1");
        metrics.recordCacheHit("l1");
        metrics.recordCacheHit("l2");

        assertEquals(2.0, registry.find("ontoiq_cache_hits_total")
                .tag("level", "l1").counter().count());
        assertEquals(1.0, registry.find("ontoiq_cache_hits_total")
                .tag("level", "l2").counter().count());
    }
}
