package com.ontoiq.ontology.ops;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class OntologyAdminQueryServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final OntologyAdminQueryService queryService = new OntologyAdminQueryService(jdbc);

    @Test
    void instancesReturnsEmptyWhenNoRows() {
        when(jdbc.queryForList(contains("FROM ont_instance"))).thenReturn(Collections.emptyList());

        List<Map<String, Object>> result = queryService.instances(null);

        assertTrue(result.isEmpty());
        // 应该只有 1 次数据库查询，不再额外查同义词和映射
        verify(jdbc).queryForList(contains("FROM ont_instance"));
        verifyNoMoreInteractions(jdbc);
    }

    @Test
    void instancesBatchesSynonymsAndMappingsInMemory() {
        when(jdbc.queryForList(contains("FROM ont_instance"))).thenReturn(List.of(
                Map.of("id", 101L, "code", "E11", "name_cn", "2型糖尿病", "remark", "标准诊断",
                        "class_code", "CLS_DISEASE", "class_name", "疾病"),
                Map.of("id", 102L, "code", "D_METFORMIN", "name_cn", "二甲双胍", "remark", "",
                        "class_code", "CLS_DRUG", "class_name", "药品")));

        when(jdbc.queryForList(contains("FROM ont_synonym WHERE instance_id IN"), any(Object[].class)))
                .thenReturn(List.of(
                        Map.of("instance_id", 101L, "term", "II型糖尿病"),
                        Map.of("instance_id", 101L, "term", "型糖尿病"),
                        Map.of("instance_id", 102L, "term", "格华止")));

        when(jdbc.queryForList(contains("FROM ont_mapping"), any(Object[].class)))
                .thenReturn(List.of(
                        Map.of("ref_id", 102L, "table_name", "fact_medication",
                                "column_name", "drug_code", "value_expr", "{t}.drug_code = 'D_METFORMIN'")));

        List<Map<String, Object>> result = queryService.instances("");

        assertEquals(2, result.size());

        Map<String, Object> first = result.get(0);
        assertEquals("E11", first.get("code"));
        assertEquals("2型糖尿病", first.get("nameCn"));
        assertEquals("标准诊断", first.get("remark"));
        assertEquals("CLS_DISEASE", first.get("classCode"));
        assertEquals(Boolean.TRUE, first.get("protected"));
        assertEquals(List.of("II型糖尿病", "型糖尿病"), first.get("synonyms"));
        assertNull(first.get("mapping"));

        Map<String, Object> second = result.get(1);
        assertEquals("D_METFORMIN", second.get("code"));
        assertEquals(List.of("格华止"), second.get("synonyms"));
        assertNotNull(second.get("mapping"));
        @SuppressWarnings("unchecked")
        Map<String, Object> mapping = (Map<String, Object>) second.get("mapping");
        assertEquals("fact_medication", mapping.get("table"));
        assertEquals("drug_code", mapping.get("column"));
        assertEquals("{t}.drug_code = 'D_METFORMIN'", mapping.get("valueExpr"));
    }

    @Test
    void instancesFiltersByClassCode() {
        when(jdbc.queryForList(contains("WHERE c.code = ?"), any(Object[].class)))
                .thenReturn(Collections.emptyList());

        List<Map<String, Object>> result = queryService.instances("CLS_DISEASE");

        assertTrue(result.isEmpty());
        verify(jdbc).queryForList(contains("WHERE c.code = ?"), any(Object[].class));
    }
}
