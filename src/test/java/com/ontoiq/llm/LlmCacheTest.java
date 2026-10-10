package com.ontoiq.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("LLM 响应缓存组件单测")
class LlmCacheTest {

    @Test
    @DisplayName("sha256 计算产生 64 位十六进制字符串")
    void sha256_Produces64HexChars() {
        String hash = LlmCache.sha256("test-input");
        assertNotNull(hash);
        assertEquals(64, hash.length(), "SHA-256 十六进制输出必须为 64 位");
    }

    @Test
    @DisplayName("buildKey 产生确定性哈希键")
    void buildKey_DeterministicHash() {
        String key1 = LlmCache.buildKey("deepseek-flash", "问题", "DDL");
        String key2 = LlmCache.buildKey("deepseek-flash", "问题", "DDL");
        String keyDiff = LlmCache.buildKey("deepseek-flash", "不同问题", "DDL");

        assertEquals(key1, key2, "相同入参应生成相同缓存键");
        assertFalse(key1.equals(keyDiff), "不同入参应生成不同缓存键");
    }

    @Test
    @DisplayName("find 查询缓存命中与未命中")
    void find_QueriesJdbc() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LlmCache cache = new LlmCache(jdbc);

        // 未命中
        when(jdbc.query(anyString(), any(RowMapper.class), anyString()))
                .thenReturn(List.of());
        Optional<LlmCache.Entry> empty = cache.find("key1");
        assertTrue(empty.isEmpty(), "未命中时返回 Optional.empty");

        // 命中
        LlmCache.Entry entry = new LlmCache.Entry("resp", "sql");
        when(jdbc.query(anyString(), any(RowMapper.class), anyString()))
                .thenReturn(List.of(entry));
        Optional<LlmCache.Entry> hit = cache.find("key1");
        assertTrue(hit.isPresent(), "命中时返回条目");
        assertEquals("resp", hit.get().getResponseText());
        assertEquals("sql", hit.get().getSqlText());
    }

    @Test
    @DisplayName("save 区分插入与更新")
    void save_InsertAndUpdate() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LlmCache cache = new LlmCache(jdbc);

        // 不存在记录时 INSERT
        when(jdbc.queryForObject(contains("COUNT(*) FROM llm_cache"), eq(Integer.class), anyString()))
                .thenReturn(0);
        cache.save("k1", "m", "q", 10, 20, "resp", "sql");
        verify(jdbc).update(contains("INSERT INTO llm_cache"), any(), any(), any(), any(), any(), any(), any());

        // 已有记录时 UPDATE
        when(jdbc.queryForObject(contains("COUNT(*) FROM llm_cache"), eq(Integer.class), anyString()))
                .thenReturn(1);
        cache.save("k1", "m", "q", 10, 20, "resp", "sql");
        verify(jdbc).update(contains("UPDATE llm_cache"), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("save 并发插入冲突时安全降级为 UPDATE")
    void save_ConcurrentInsertCollisionFallsBackToUpdate() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LlmCache cache = new LlmCache(jdbc);

        when(jdbc.queryForObject(contains("COUNT(*) FROM llm_cache"), eq(Integer.class), anyString()))
                .thenReturn(0);
        when(jdbc.update(contains("INSERT INTO llm_cache"), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("Duplicate entry 'k1' for key 'PRIMARY'"));

        cache.save("k1", "m", "q", 10, 20, "resp", "sql");
        verify(jdbc).update(contains("UPDATE llm_cache"), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("count 与 clear 正确透传")
    void countAndClear() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LlmCache cache = new LlmCache(jdbc);

        when(jdbc.queryForObject(contains("COUNT(*) FROM llm_cache"), eq(Integer.class))).thenReturn(5);
        when(jdbc.update("DELETE FROM llm_cache")).thenReturn(5);

        assertEquals(5, cache.count());
        assertEquals(5, cache.clear());
    }

    @Test
    @DisplayName("costStats 正确聚合统计缓存条数与 Token 消耗")
    void costStats_AggregatesTokensAndCalls() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LlmCache cache = new LlmCache(jdbc);

        when(jdbc.queryForObject(contains("FROM llm_cache"), any(RowMapper.class)))
                .thenReturn(new LlmCache.CostStats(36, 120000, 8000, 128000));

        LlmCache.CostStats stats = cache.costStats();
        assertNotNull(stats);
        assertEquals(36, stats.cachedQueries());
        assertEquals(120000, stats.totalPromptTokens());
        assertEquals(8000, stats.totalCompletionTokens());
        assertEquals(128000, stats.totalTokens());
    }

    @Test
    @DisplayName("L1 内存缓存对后续重复查找直接返回且不查询 JDBC")
    void l1Cache_ServesSubsequentHitsWithoutJdbcQuery() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LlmCache cache = new LlmCache(jdbc);

        LlmCache.Entry entry = new LlmCache.Entry("resp", "sql");
        when(jdbc.query(anyString(), any(RowMapper.class), eq("key_l1")))
                .thenReturn(List.of(entry));

        // 第一次调用：击穿至 DB
        Optional<LlmCache.Entry> hit1 = cache.find("key_l1");
        assertTrue(hit1.isPresent());
        verify(jdbc, times(1)).query(anyString(), any(RowMapper.class), eq("key_l1"));

        // 第二次调用：直接从 L1 内存缓存返回，不再调用 jdbc.query
        Optional<LlmCache.Entry> hit2 = cache.find("key_l1");
        assertTrue(hit2.isPresent());
        assertEquals("resp", hit2.get().getResponseText());
        verify(jdbc, times(1)).query(anyString(), any(RowMapper.class), eq("key_l1")); // 次数仍为 1

        // 清空缓存后再次查找：又会查询 JDBC
        cache.clear();
        cache.find("key_l1");
        verify(jdbc, times(2)).query(anyString(), any(RowMapper.class), eq("key_l1"));
    }
}
