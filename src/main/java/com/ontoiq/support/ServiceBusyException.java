package com.ontoiq.support;

/**
 * 服务暂不可用（过载 / 超时），经 GlobalExceptionHandler 映射为 HTTP 503 + B0503。
 */
public class ServiceBusyException extends RuntimeException {

    public ServiceBusyException(String message) {
        super(message);
    }
}