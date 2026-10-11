package com.ontoiq.support;

import ch.qos.logback.classic.pattern.ThrowableHandlingConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;

/**
 * 生产 JSON 日志异常堆栈转换器：
 * 将多行异常调用栈转义压缩为单行 JSON 安全字符串，配合 %nopex 避免在 JSON 外裸露折行堆栈破坏日志结构。
 */
public class JsonStackTraceConverter extends ThrowableHandlingConverter {

    @Override
    public String convert(ILoggingEvent event) {
        IThrowableProxy tp = event.getThrowableProxy();
        if (tp == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(512);
        appendThrowable(sb, tp);
        return JsonMessageConverter.escape(sb.toString());
    }

    private void appendThrowable(StringBuilder sb, IThrowableProxy tp) {
        sb.append(tp.getClassName());
        if (tp.getMessage() != null) {
            sb.append(": ").append(tp.getMessage());
        }
        StackTraceElementProxy[] steps = tp.getStackTraceElementProxyArray();
        if (steps != null) {
            for (StackTraceElementProxy step : steps) {
                sb.append("\n\tat ").append(step.toString());
            }
        }
        if (tp.getCause() != null) {
            sb.append("\nCaused by: ");
            appendThrowable(sb, tp.getCause());
        }
    }
}
