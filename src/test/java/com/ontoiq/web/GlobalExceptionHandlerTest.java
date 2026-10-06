package com.ontoiq.web;

import com.ontoiq.support.ServiceBusyException;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * GlobalExceptionHandler 转译单测：服务不可用映射 503 + B0503。
 */
class GlobalExceptionHandlerTest {

    @Test
    void serviceBusyMapsTo503WithCodeB0503() {
        // 准备
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        // 执行
        ResponseEntity<Map<String, String>> resp = handler.serviceBusy(new ServiceBusyException("对比服务繁忙，请稍后重试"));

        // 断言
        assertEquals(503, resp.getStatusCode().value(), "服务不可用应返回 HTTP 503");
        assertEquals("B0503", resp.getBody().get("code"), "错误码应为 B0503");
        assertEquals("对比服务繁忙，请稍后重试", resp.getBody().get("message"));
    }

    @Test
    void serverErrorMapsTo500WithDesensitizedMessage() {
        // 准备
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        // 执行
        ResponseEntity<Map<String, String>> resp = handler.serverError(new RuntimeException("SQL syntax error at line 1 table secret_tbl"));

        // 断言
        assertEquals(500, resp.getStatusCode().value(), "系统未知异常应返回 HTTP 500");
        assertEquals("B0500", resp.getBody().get("code"), "错误码应为 B0500");
        assertEquals("服务内部错误，请稍后重试", resp.getBody().get("message"), "错误信息必须脱敏，不能暴露底层异常详情");
    }
}