package com.ontoiq.llm;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;

/**
 * LLM 响应双级缓存（L1 本地 Caffeine + L2 数据库 llm_cache 表）。
 * 缓存键 = SHA256(model + '|' + question + '|' + SHA256(ddl))。
 * 相同模型、相同问题、相同表结构优先命中内存缓存（< 0.1ms），未命中则击穿至数据库（~2ms），
 * 保证演示可复现且并发性能极致提升。
 */
@Component
public class LlmCache {

    private final JdbcTemplate jdbcTemplate;
    private final com.ontoiq.metrics.OntoIqMetrics metrics;

    /** L1 本地内存高速缓存：最大 10,000 条，过期时间 1 小时 */
    private final Cache<String, Entry> l1Cache = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofHours(1))
            .recordStats()
            .build();

    public LlmCache(JdbcTemplate jdbcTemplate) {
        this(jdbcTemplate, null);
    }

    @Autowired
    public LlmCache(JdbcTemplate jdbcTemplate, com.ontoiq.metrics.OntoIqMetrics metrics) {
        this.jdbcTemplate = jdbcTemplate;
        this.metrics = metrics;
    }

    /** 缓存条目 */
    public static final class Entry {
        private final String responseText;
        private final String sqlText;

        public Entry(String responseText, String sqlText) {
            this.responseText = responseText;
            this.sqlText = sqlText;
        }

        public String getResponseText() {
            return responseText;
        }

        public String getSqlText() {
            return sqlText;
        }

        @Override
        public String toString() {
            return "Entry{responseTextLength=" + (responseText == null ? 0 : responseText.length())
                    + ", sqlTextLength=" + (sqlText == null ? 0 : sqlText.length()) + '}';
        }
    }

    /** Token 消耗与成本量化统计数据载体 */
    public record CostStats(long cachedQueries, long totalPromptTokens, long totalCompletionTokens, long totalTokens) {
    }

    /**
     * 聚合统计 llm_cache 中的调用次数与 Token 消耗
     */
    public CostStats costStats() {
        CostStats stats = jdbcTemplate.queryForObject(
                "SELECT COUNT(*), "
                        + "COALESCE(SUM(prompt_tokens), 0), "
                        + "COALESCE(SUM(completion_tokens), 0), "
                        + "COALESCE(SUM(COALESCE(prompt_tokens, 0) + COALESCE(completion_tokens, 0)), 0) "
                        + "FROM llm_cache",
                (rs, rowNum) -> new CostStats(
                        rs.getLong(1),
                        rs.getLong(2),
                        rs.getLong(3),
                        rs.getLong(4)
                )
        );
        return stats != null ? stats : new CostStats(0, 0, 0, 0);
    }

    public Optional<Entry> find(String cacheKey) {
        Entry cached = l1Cache.getIfPresent(cacheKey);
        if (cached != null) {
            if (metrics != null) {
                metrics.recordCacheHit("l1");
            }
            return Optional.of(cached);
        }
        Optional<Entry> dbEntry = jdbcTemplate.query(
                "SELECT response_text, sql_text FROM llm_cache WHERE cache_key = ?",
                (rs, rowNum) -> new Entry(rs.getString(1), rs.getString(2)), cacheKey).stream().findFirst();
        dbEntry.ifPresent(entry -> {
            l1Cache.put(cacheKey, entry);
            if (metrics != null) {
                metrics.recordCacheHit("l2");
            }
        });
        return dbEntry;
    }

    public void save(String cacheKey, String model, String question, Integer promptTokens,
                     Integer completionTokens, String responseText, String sqlText) {
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM llm_cache WHERE cache_key = ?", Integer.class, cacheKey);
        if (existing != null && existing > 0) {
            updateEntry(cacheKey, model, question, promptTokens, completionTokens, responseText, sqlText);
        } else {
            try {
                jdbcTemplate.update(
                        "INSERT INTO llm_cache (cache_key, model, question, prompt_tokens, completion_tokens,"
                                + " response_text, sql_text) VALUES (?, ?, ?, ?, ?, ?, ?)",
                        cacheKey, model, question, promptTokens, completionTokens, responseText, sqlText);
            } catch (DataIntegrityViolationException e) {
                // 并发写入相同 cacheKey 时唯一键冲突，安全降级为更新现有记录
                updateEntry(cacheKey, model, question, promptTokens, completionTokens, responseText, sqlText);
            }
        }
        l1Cache.put(cacheKey, new Entry(responseText, sqlText));
    }

    private void updateEntry(String cacheKey, String model, String question, Integer promptTokens,
                             Integer completionTokens, String responseText, String sqlText) {
        jdbcTemplate.update(
                "UPDATE llm_cache SET model = ?, question = ?, prompt_tokens = ?, completion_tokens = ?,"
                        + " response_text = ?, sql_text = ?, update_time = CURRENT_TIMESTAMP WHERE cache_key = ?",
                model, question, promptTokens, completionTokens, responseText, sqlText, cacheKey);
    }

    public Integer count() {
        Integer n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM llm_cache", Integer.class);
        return n == null ? 0 : n;
    }

    /** 清空缓存，返回清除条数 */
    public Integer clear() {
        l1Cache.invalidateAll();
        return jdbcTemplate.update("DELETE FROM llm_cache");
    }

    /** 返回 L1 内存缓存命中统计数据 */
    public CacheStats l1CacheStats() {
        return l1Cache.stats();
    }

    /** SHA256 十六进制 */
    public static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 组装缓存键 */
    public static String buildKey(String model, String question, String ddl) {
        return sha256(model + "|" + question + "|" + sha256(ddl));
    }
}
