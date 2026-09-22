package com.ontoiq.ontology.ops;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 本体运维查询服务：
 * 负责实例列表及关联详情（同义词、物理映射）的批量读取与内存装配，
 * 将查询开销从 1+2N 次往返降低到固定的 3 次（空列表仅 1 次）。
 * 当实例数超过 IN_CHUNK_SIZE 时分片执行，防止超出数据库参数限制。
 */
@Service
public class OntologyAdminQueryService {

    private static final String MAPPING_KIND_INSTANCE = "instance";
    /** IN 子句最大参数数量；超出时分片分批查询 */
    private static final int IN_CHUNK_SIZE = 500;

    private final JdbcTemplate jdbc;

    public OntologyAdminQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 实例列表（批量读取，含同义词/映射/保护标记）；classCode 为空返回全部。
     */
    public List<Map<String, Object>> instances(String classCode) {
        String base = "SELECT i.id, i.code, i.name_cn, i.remark, c.code AS class_code, c.name_cn AS class_name"
                + " FROM ont_instance i JOIN ont_class c ON c.id = i.class_id";
        List<Map<String, Object>> rows = (classCode == null || classCode.isBlank())
                ? jdbc.queryForList(base + " ORDER BY c.sort_no, i.code")
                : jdbc.queryForList(base + " WHERE c.code = ? ORDER BY c.sort_no, i.code", classCode);
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }

        List<Long> instanceIds = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            instanceIds.add(((Number) row.get("id")).longValue());
        }

        Map<Long, List<String>> synonymsMap = batchQuerySynonyms(instanceIds);
        Map<Long, Map<String, Object>> mappingsMap = batchQueryMappings(instanceIds);

        List<Map<String, Object>> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Long id = ((Number) row.get("id")).longValue();
            Map<String, Object> item = new LinkedHashMap<>(8);
            item.put("code", String.valueOf(row.get("code")));
            item.put("nameCn", String.valueOf(row.get("name_cn")));
            item.put("remark", row.get("remark") == null ? "" : String.valueOf(row.get("remark")));
            item.put("classCode", String.valueOf(row.get("class_code")));
            item.put("className", String.valueOf(row.get("class_name")));
            item.put("protected", OntologyWriteService.PROTECTED_INSTANCE_CODES.contains(row.get("code")));
            item.put("synonyms", synonymsMap.getOrDefault(id, Collections.emptyList()));
            item.put("mapping", mappingsMap.get(id));
            result.add(item);
        }
        return result;
    }

    private Map<Long, List<String>> batchQuerySynonyms(List<Long> instanceIds) {
        Map<Long, List<String>> map = new LinkedHashMap<>();
        for (List<Long> chunk : partition(instanceIds)) {
            String inSql = String.join(",", Collections.nCopies(chunk.size(), "?"));
            String sql = "SELECT instance_id, term FROM ont_synonym WHERE instance_id IN (" + inSql + ") ORDER BY id";
            List<Map<String, Object>> rows = jdbc.queryForList(sql, chunk.toArray());
            for (Map<String, Object> row : rows) {
                Long instanceId = ((Number) row.get("instance_id")).longValue();
                String term = String.valueOf(row.get("term"));
                map.computeIfAbsent(instanceId, k -> new ArrayList<>()).add(term);
            }
        }
        return map;
    }

    private Map<Long, Map<String, Object>> batchQueryMappings(List<Long> instanceIds) {
        Map<Long, Map<String, Object>> map = new LinkedHashMap<>();
        for (List<Long> chunk : partition(instanceIds)) {
            String inSql = String.join(",", Collections.nCopies(chunk.size(), "?"));
            String sql = "SELECT ref_id, table_name, column_name, value_expr FROM ont_mapping"
                    + " WHERE kind = ? AND ref_id IN (" + inSql + ")";
            Object[] params = new Object[chunk.size() + 1];
            params[0] = MAPPING_KIND_INSTANCE;
            for (int i = 0; i < chunk.size(); i++) {
                params[i + 1] = chunk.get(i);
            }
            List<Map<String, Object>> rows = jdbc.queryForList(sql, params);
            for (Map<String, Object> row : rows) {
                Long refId = ((Number) row.get("ref_id")).longValue();
                Map<String, Object> mapping = new LinkedHashMap<>(4);
                mapping.put("table", String.valueOf(row.get("table_name")));
                mapping.put("column", String.valueOf(row.get("column_name")));
                mapping.put("valueExpr", String.valueOf(row.get("value_expr")));
                map.put(refId, mapping);
            }
        }
        return map;
    }

    /**
     * 将列表按 IN_CHUNK_SIZE 切片；单次查询不超过 IN_CHUNK_SIZE 个参数，
     * 防止 MySQL max_allowed_packet 超限。
     */
    private static <T> List<List<T>> partition(List<T> list) {
        if (list.size() <= IN_CHUNK_SIZE) {
            return List.of(list);
        }
        List<List<T>> chunks = new ArrayList<>();
        for (int i = 0; i < list.size(); i += IN_CHUNK_SIZE) {
            chunks.add(list.subList(i, Math.min(i + IN_CHUNK_SIZE, list.size())));
        }
        return chunks;
    }
}
