package com.ontoiq.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonMessageConverterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void 转义双引号与反斜杠() {
        assertEquals("say \\\"hi\\\"", JsonMessageConverter.escape("say \"hi\""));
        assertEquals("a\\\\b", JsonMessageConverter.escape("a\\b"));
    }

    @Test
    void 转义控制字符保证单行() {
        assertEquals("a\\nb", JsonMessageConverter.escape("a\nb"));
        assertEquals("a\\rb", JsonMessageConverter.escape("a\rb"));
        assertEquals("a\\tb", JsonMessageConverter.escape("a\tb"));
        assertEquals("\\u0000", JsonMessageConverter.escape("\u0000"));
    }

    @Test
    void null转为空串() {
        assertEquals("", JsonMessageConverter.escape(null));
    }

    @Test
    void 多行消息转义后仍是合法JSON() throws Exception {
        String raw = "第一行\n第二行\t含\"引号\"与\\反斜杠";
        String json = "{\"message\":\"" + JsonMessageConverter.escape(raw) + "\"}";

        assertTrue(json.indexOf('\n') < 0, "转义后不应残留裸换行");

        Map<?, ?> parsed = objectMapper.readValue(json, Map.class);
        assertEquals(raw, parsed.get("message"), "解析回来应与原文一致");
    }
}
