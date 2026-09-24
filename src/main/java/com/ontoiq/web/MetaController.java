package com.ontoiq.web;

import com.ontoiq.config.LlmProperties;
import com.ontoiq.llm.LlmCache;
import com.ontoiq.llm.LlmClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 元数据端点：数据源表结构、LLM 状态、缓存管理。
 *
 */
@RestController
@RequestMapping("/api/meta")
public class MetaController {

    private final JdbcTemplate jdbcTemplate;
    private final LlmProperties llmProperties;
    private final LlmCache llmCache;
    private final LlmClient llmClient;

    public MetaController(JdbcTemplate jdbcTemplate, LlmProperties llmProperties,
                          LlmCache llmCache, LlmClient llmClient) {
        this.jdbcTemplate = jdbcTemplate;
        this.llmProperties = llmProperties;
        this.llmCache = llmCache;
        this.llmClient = llmClient;
    }

    /**
     * 全部数据表：名称、注释、精确行数、列清单
     */
    @GetMapping("/tables")
    public List<Map<String, Object>> tables() {
        List<Map<String, Object>> tableInfos = jdbcTemplate.queryForList(
                "SELECT table_name AS name, table_comment AS comment FROM information_schema.tables"
                        + " WHERE table_schema = DATABASE() ORDER BY table_name");
        Map<String, List<Map<String, Object>>> columnsByTable = new LinkedHashMap<>(64);
        jdbcTemplate.query(
                "SELECT table_name, column_name, column_type, column_comment FROM information_schema.columns"
                        + " WHERE table_schema = DATABASE() ORDER BY table_name, ordinal_position", rs -> {
                    Map<String, Object> col = new LinkedHashMap<>(8);
                    col.put("name", rs.getString("column_name"));
                    col.put("type", rs.getString("column_type"));
                    col.put("comment", rs.getString("column_comment"));
                    columnsByTable.computeIfAbsent(rs.getString("table_name"), k -> new ArrayList<>(16)).add(col);
                });

        List<Map<String, Object>> result = new ArrayList<>(tableInfos.size());
        for (Map<String, Object> t : tableInfos) {
            String name = String.valueOf(t.get("name"));
            Long rowCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM `" + name + "`", Long.class);
            Map<String, Object> item = new LinkedHashMap<>(8);
            item.put("name", name);
            item.put("comment", t.get("comment"));
            item.put("rowCount", rowCount);
            item.put("columns", columnsByTable.getOrDefault(name, List.of()));
            result.add(item);
        }
        return result;
    }

    /**
     * LLM 配置与运行状态（不暴露 api-key）
     */
    @GetMapping("/llm-status")
    public Map<String, Object> llmStatus() {
        Map<String, Object> status = new LinkedHashMap<>(8);
        status.put("enabled", llmProperties.getEnabled());
        status.put("model", llmProperties.getModel());
        status.put("baseUrl", llmProperties.getBaseUrl());
        status.put("cacheEntries", llmCache.count());
        status.put("lastMode", llmClient.getLastMode());
        return status;
    }

    /**
     * 清空 LLM 缓存（演示前重置用）
     */
    @PostMapping("/llm-cache/clear")
    public Map<String, Object> clearCache() {
        Map<String, Object> body = new LinkedHashMap<>(4);
        body.put("cleared", llmCache.clear());
        return body;
    }

    /**
     * Token 消耗与成本量化统计（基于 llm_cache 真实聚合数据）
     */
    @GetMapping("/cost-summary")
    public Map<String, Object> costSummary() {
        LlmCache.CostStats stats = llmCache.costStats();
        // DeepSeek 官方标准：输入 1 元 / 百万 tokens，输出 2 元 / 百万 tokens
        double inputPricePerMillion = 1.0;
        double outputPricePerMillion = 2.0;

        double traditionalCostCny = (stats.totalPromptTokens() * inputPricePerMillion
                + stats.totalCompletionTokens() * outputPricePerMillion) / 1_000_000.0;
        double traditionalCostRounded = Math.round(traditionalCostCny * 10000.0) / 10000.0;

        Map<String, Object> traditional = new LinkedHashMap<>();
        traditional.put("cachedQueries", stats.cachedQueries());
        traditional.put("promptTokens", stats.totalPromptTokens());
        traditional.put("completionTokens", stats.totalCompletionTokens());
        traditional.put("totalTokens", stats.totalTokens());
        traditional.put("estimatedCostCny", traditionalCostRounded);
        traditional.put("avgTokensPerQuery", stats.cachedQueries() > 0
                ? Math.round((double) stats.totalTokens() / stats.cachedQueries())
                : 0L);

        Map<String, Object> ontology = new LinkedHashMap<>();
        ontology.put("cachedQueries", stats.cachedQueries());
        ontology.put("promptTokens", 0L);
        ontology.put("completionTokens", 0L);
        ontology.put("totalTokens", 0L);
        ontology.put("estimatedCostCny", 0.0);
        ontology.put("avgTokensPerQuery", 0L);

        Map<String, Object> result = new LinkedHashMap<>(8);
        result.put("traditional", traditional);
        result.put("ontology", ontology);
        result.put("costSavingsCny", traditionalCostRounded);
        result.put("costSavingsPercent", stats.totalTokens() > 0 ? "100%" : "0%");
        result.put("pricingStandard", "DeepSeek V3 (输入 1.0元/M tokens, 输出 2.0元/M tokens)");
        return result;
    }
}
