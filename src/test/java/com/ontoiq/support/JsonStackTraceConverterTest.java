package com.ontoiq.support;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DisplayName("JsonStackTraceConverter 单元测试")
class JsonStackTraceConverterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("无异常时返回空字符串")
    void convert_noException_returnsEmpty() {
        JsonStackTraceConverter converter = new JsonStackTraceConverter();
        ILoggingEvent event = mock(ILoggingEvent.class);
        when(event.getThrowableProxy()).thenReturn(null);

        assertEquals("", converter.convert(event));
    }

    @Test
    @DisplayName("有异常时转换为单行且符合合法 JSON 语法的堆栈")
    void convert_withException_escapesProperly() throws Exception {
        JsonStackTraceConverter converter = new JsonStackTraceConverter();
        ILoggingEvent event = mock(ILoggingEvent.class);

        Exception root = new IllegalArgumentException("invalid argument \"val\"");
        Exception wrapper = new RuntimeException("operation failed", root);
        ThrowableProxy proxy = new ThrowableProxy(wrapper);
        when(event.getThrowableProxy()).thenReturn(proxy);

        String converted = converter.convert(event);
        assertFalse(converted.contains("\n"), "输出不应包含裸换行符");
        assertTrue(converted.contains("operation failed"));
        assertTrue(converted.contains("Caused by:"));
        assertTrue(converted.contains("invalid argument \\\"val\\\""));

        String json = "{\"stackTrace\":\"" + converted + "\"}";
        Map<?, ?> parsed = objectMapper.readValue(json, Map.class);
        assertNotNull(parsed.get("stackTrace"));
    }
}
