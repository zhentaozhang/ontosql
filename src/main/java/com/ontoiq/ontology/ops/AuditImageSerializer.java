package com.ontoiq.ontology.ops;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 审计镜像构建与序列化器：
 * 负责实例/同义词/映射的前后状态快照组织及 JSON 序列化，独立于数据库事务。
 */
@Component
public class AuditImageSerializer {

    private static final com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>> IMAGE_TYPE =
            new com.fasterxml.jackson.core.type.TypeReference<>() {};

    private final ObjectMapper objectMapper;

    public AuditImageSerializer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> parseImage(String json) {
        if (json == null || "null".equals(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, IMAGE_TYPE);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("审计镜像解析失败: " + e.getMessage(), e);
        }
    }

    public String toJson(Map<String, Object> image) {
        if (image == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(image);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("审计镜像序列化失败: " + e.getMessage(), e);
        }
    }

    public Map<String, Object> instanceImage(String classCode, String code, String nameCn, Object remark) {
        Map<String, Object> m = new LinkedHashMap<>(4);
        m.put("classCode", classCode);
        m.put("code", code);
        m.put("nameCn", nameCn);
        m.put("remark", remark);
        return m;
    }

    public Map<String, Object> synonymImage(String term, String instanceCode) {
        Map<String, Object> m = new LinkedHashMap<>(2);
        m.put("term", term);
        m.put("instanceCode", instanceCode);
        return m;
    }

    public Map<String, Object> mappingImage(String instanceCode, OpsRequests.MappingBody mapping) {
        return mappingImage(instanceCode, mapping.getTable(), mapping.getColumn(), mapping.getValueExpr());
    }

    public Map<String, Object> mappingImage(String instanceCode, String table, String column, String valueExpr) {
        Map<String, Object> m = new LinkedHashMap<>(4);
        m.put("instanceCode", instanceCode);
        m.put("table", table);
        m.put("column", column);
        m.put("valueExpr", valueExpr);
        return m;
    }
}
