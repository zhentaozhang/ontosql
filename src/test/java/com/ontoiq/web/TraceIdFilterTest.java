package com.ontoiq.web;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TraceIdFilterTest {

    @Test
    void validTraceId_isRetained() throws Exception {
        TraceIdFilter filter = new TraceIdFilter();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "req-12345_abc");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilterInternal(request, response, chain);

        assertEquals("req-12345_abc", response.getHeader("X-Request-Id"));
        verify(chain).doFilter(request, response);
    }

    @Test
    void maliciousTraceId_isSanitizedToUUID() throws Exception {
        TraceIdFilter filter = new TraceIdFilter();
        MockHttpServletRequest request = new MockHttpServletRequest();
        // 包含引号、花括号等尝试破坏 JSON 日志结构的非法字符
        request.addHeader("X-Request-Id", "\"},{\"evil\":\"inject\"");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilterInternal(request, response, chain);

        String resultId = response.getHeader("X-Request-Id");
        assertNotNull(resultId);
        assertNotEquals("\"},{\"evil\":\"inject\"", resultId);
        // 验证回退生成了标准合规 UUID
        assertTrue(resultId.matches("^[0-9a-fA-F-]{36}$"), "不合规 traceId 应被重置为标准 UUID");
        verify(chain).doFilter(request, response);
    }
}
