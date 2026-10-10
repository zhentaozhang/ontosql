package com.ontoiq.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ontoiq.config.LlmProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("LLM 客户端防线与降级单测")
class LlmClientTest {

    private LlmProperties properties;
    private LlmCache cache;
    private MockLlmGenerator mockGenerator;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        properties = new LlmProperties();
        properties.setEnabled(true);
        properties.setBaseUrl("http://127.0.0.1:65534"); // 指向本地无效端口触发连接拒绝
        properties.setApiKey("sk-test-mock-key");
        properties.setModel("deepseek-flash");
        properties.setTimeoutMs(1000L);
        properties.setConnectTimeoutMs(500L);
        properties.setMaxTokens(1000);
        properties.setTemperature(0.0);
        properties.setRetries(1);

        cache = mock(LlmCache.class);
        mockGenerator = mock(MockLlmGenerator.class);
        objectMapper = new ObjectMapper();
    }

    @Test
    @DisplayName("当 enabled 为 false 时直接降级走 Mock")
    void generate_WhenDisabled_FallsBackToMock() {
        properties.setEnabled(false);
        when(mockGenerator.generateContent(anyString()))
                .thenReturn("SELECT COUNT(*) FROM dim_patient");

        LlmClient client = new LlmClient(properties, cache, mockGenerator, objectMapper);
        LlmClient.GenerationResult result = client.generate("有多少患者", "CREATE TABLE dim_patient...");

        assertEquals("mock", result.getMode());
        assertEquals("mock", client.getLastMode());
        assertNotNull(result.getFallbackReason());
        assertTrue(result.getFallbackReason().contains("enabled=false"));
        verify(cache, never()).find(anyString());
    }

    @Test
    @DisplayName("当 apiKey 为空或空白字符时直接降级走 Mock")
    void generate_WhenApiKeyBlank_FallsBackToMock() {
        properties.setApiKey("   ");
        when(mockGenerator.generateContent(anyString()))
                .thenReturn("SELECT COUNT(*) FROM dim_patient");

        LlmClient client = new LlmClient(properties, cache, mockGenerator, objectMapper);
        LlmClient.GenerationResult result = client.generate("有多少患者", "CREATE TABLE dim_patient...");

        assertEquals("mock", result.getMode());
        assertNotNull(result.getFallbackReason());
        assertTrue(result.getFallbackReason().contains("api-key 为空"));
        verify(cache, never()).find(anyString());
    }

    @Test
    @DisplayName("当缓存命中时直接返回缓存结果且不发生网络请求")
    void generate_WhenCacheHit_ReturnsCachedResult() {
        LlmCache.Entry entry = new LlmCache.Entry(
                "```sql\nSELECT COUNT(*) FROM dim_patient\n```",
                "SELECT COUNT(*) FROM dim_patient");
        when(cache.find(anyString())).thenReturn(Optional.of(entry));

        LlmClient client = new LlmClient(properties, cache, mockGenerator, objectMapper);
        LlmClient.GenerationResult result = client.generate("有多少患者", "CREATE TABLE dim_patient...");

        assertEquals("llm-cache", result.getMode());
        assertEquals("llm-cache", client.getLastMode());
        assertEquals("SELECT COUNT(*) FROM dim_patient", result.getSql());
        assertNull(result.getFallbackReason());
        verify(mockGenerator, never()).generateContent(anyString());
    }

    @Test
    @DisplayName("网络异常并重试耗尽后优雅降级为 Mock 并记录错误原因")
    void generate_WhenNetworkFails_RetriesAndFallsBackToMock() {
        when(cache.find(anyString())).thenReturn(Optional.empty());
        when(mockGenerator.generateContent(anyString()))
                .thenReturn("SELECT COUNT(*) FROM dim_patient");

        LlmClient client = new LlmClient(properties, cache, mockGenerator, objectMapper);
        LlmClient.GenerationResult result = client.generate("有多少患者", "CREATE TABLE dim_patient...");

        assertEquals("mock", result.getMode());
        assertEquals("mock", client.getLastMode());
        assertNotNull(result.getFallbackReason());
        assertTrue(result.getFallbackReason().contains("LLM 调用失败已重试"),
                "应说明重试耗尽原因: " + result.getFallbackReason());
    }

    @Test
    @DisplayName("当熔断器处于 OPEN 状态时快速失败降级为 Mock 且不触发远程请求")
    void generate_WhenCircuitBreakerOpen_FastFailsWithMock() {
        when(cache.find(anyString())).thenReturn(Optional.empty());
        when(mockGenerator.generateContent(anyString()))
                .thenReturn("SELECT COUNT(*) FROM dim_patient");

        LlmCircuitBreaker circuitBreaker = mock(LlmCircuitBreaker.class);
        when(circuitBreaker.allowRequest()).thenReturn(false);

        LlmClient client = new LlmClient(properties, cache, mockGenerator, objectMapper, circuitBreaker);
        LlmClient.GenerationResult result = client.generate("有多少患者", "CREATE TABLE dim_patient...");

        assertEquals("mock", result.getMode());
        assertNotNull(result.getFallbackReason());
        assertTrue(result.getFallbackReason().contains("熔断器处于 OPEN 状态"),
                "应包含熔断快速失败说明: " + result.getFallbackReason());
    }
}
