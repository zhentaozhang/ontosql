package com.ontoiq.ontology;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OntologyRepositoryReloadTest {

    @Test
    void reload重建模型并换引用() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        // Map.of 禁止 null 值，含 null 的行用 HashMap 手工填充
        Map<String, Object> classRow = new HashMap<>(16);
        classRow.put("id", 1L);
        classRow.put("code", "CLS_DRUG");
        classRow.put("name_cn", "药品");
        classRow.put("parent_id", null);
        classRow.put("color", "#34d399");
        classRow.put("sort_no", 1);
        classRow.put("remark", null);
        // 所有 queryForList 默认空表，ont_class 查询返回一行
        when(jdbc.queryForList(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("FROM ont_class")) {
                return new ArrayList<>(List.of(classRow));
            }
            return new ArrayList<Map<String, Object>>();
        });
        OntologyRepository repository = new OntologyRepository(jdbc);
        OntologyModel before = repository.getModel();
        assertNotNull(before.classByCode("CLS_DRUG"), "初始加载应含药品类");

        OntologyModel after = repository.reload();

        assertNotSame(before, after, "reload 应换新模型引用");
        assertNotNull(after.classByCode("CLS_DRUG"), "reload 后数据仍在");
        assertSame(after, repository.getModel(), "getModel 返回最新模型");
        verify(jdbc, atLeast(2)).queryForList(anyString());
    }

    @Test
    void mappingsResolveRefCodesWithoutPerRowQueries() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Map<String, Object> classRow = new HashMap<>(16);
        classRow.put("id", 1L);
        classRow.put("code", "CLS_DRUG");
        classRow.put("name_cn", "药品");
        classRow.put("parent_id", null);
        classRow.put("color", "#34d399");
        classRow.put("sort_no", 1);
        classRow.put("remark", null);
        Map<String, Object> instanceRow = new HashMap<>(8);
        instanceRow.put("id", 10L);
        instanceRow.put("code", "D_INST");
        instanceRow.put("name_cn", "某药");
        instanceRow.put("remark", null);
        instanceRow.put("class_code", "CLS_DRUG");
        Map<String, Object> mappingRow = new HashMap<>(16);
        mappingRow.put("kind", "instance");
        mappingRow.put("ref_id", 10L);
        mappingRow.put("table_name", "fact_medication");
        mappingRow.put("column_name", "drug_id");
        mappingRow.put("join_condition", null);
        mappingRow.put("value_expr", null);
        when(jdbc.queryForList(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("FROM ont_class")) {
                return new ArrayList<>(List.of(classRow));
            }
            if (sql.contains("FROM ont_instance")) {
                return new ArrayList<>(List.of(instanceRow));
            }
            if (sql.contains("FROM ont_mapping")) {
                return new ArrayList<>(List.of(mappingRow));
            }
            return new ArrayList<Map<String, Object>>();
        });
        OntologyRepository repository = new OntologyRepository(jdbc);

        OntologyModel m = repository.getModel();

        OntologyModel.OntMapping mapping = m.instanceMapping("D_INST");
        assertNotNull(mapping, "映射 ref_code 应解析为实例 code（预载 id->code 内存解析）");
        assertEquals("fact_medication", mapping.getTableName(), "映射表名应保留");
        verify(jdbc, never()).queryForList(contains("WHERE id"), any(Class.class), any());
    }

    @Test
    void reload运行时重建失败回退模型引用() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString())).thenReturn(new ArrayList<Map<String, Object>>());
        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(5L);
        OntologyRepository repository = new OntologyRepository(jdbc);
        OntologyModel before = repository.getModel();

        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        doThrow(new IllegalStateException("rebuild boom")).when(publisher)
                .publishEvent(any(OntologyModelReloadedEvent.class));
        ReflectionTestUtils.setField(repository, "eventPublisher", publisher);

        assertThrows(IllegalStateException.class, repository::reload);
        assertSame(before, repository.getModel(), "监听方重建失败应回退模型引用，避免版本错位");
    }
}
