package com.ontoiq.web;

import com.ontoiq.config.LlmProperties;
import com.ontoiq.llm.LlmCache;
import com.ontoiq.llm.LlmClient;
import com.ontoiq.metrics.OntoIqMetrics;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "系统元数据与成本统计", description = "物理表结构字典、LLM 运行状态、缓存运维及 Token 成本量化分析")
@RestController
@RequestMapping("/api/meta")
public class MetaController {

    private final JdbcTemplate jdbcTemplate;
    private final LlmProperties llmProperties;
    private final LlmCache llmCache;
    private final LlmClient llmClient;
    private final OntoIqMetrics metrics;

    public MetaController(JdbcTemplate jdbcTemplate, LlmProperties llmProperties,
                          LlmCache llmCache, LlmClient llmClient, OntoIqMetrics metrics) {
        this.jdbcTemplate = jdbcTemplate;
        this.llmProperties = llmProperties;
        this.llmCache = llmCache;
        this.llmClient = llmClient;
        this.metrics = metrics;
    }

    /**
     * 全部数据表：名称、注释、预估行数、列清单（单次元数据批量读取，避免 N+1 全表扫描）
     */
    @Operation(summary = "查询数据源物理表字典", description = "批量获取业务库所有数据表名、注释、预估行数及列清单")
    @GetMapping("/tables")
    public List<Map<String, Object>> tables() {
        List<Map<String, Object>> tableInfos = jdbcTemplate.queryForList(
                "SELECT table_name AS name, table_comment AS comment, table_rows AS row_count FROM information_schema.tables"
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
            Object rows = t.get("row_count");
            Long rowCount = rows == null ? 0L : ((Number) rows).longValue();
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
    @Operation(summary = "查询 LLM 运行状态与缓存计数", description = "获取当前大模型启用状态、模型版本及缓存记录总数（脱敏密钥）")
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

    @Operation(summary = "清空 LLM 生成缓存", description = "清空 llm_cache 历史缓存记录（需 ADMIN 权限）")
    @PostMapping("/llm-cache/clear")
    public Map<String, Object> clearCache() {
        Map<String, Object> body = new LinkedHashMap<>(4);
        body.put("cleared", llmCache.clear());
        return body;
    }

    @Operation(summary = "Token 消耗与成本量化统计", description = "对比传统大模型与本体增强管线的 Token 消耗量与财务节省比例")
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
        ontology.put("cachedQueries", (long) metrics.ontologyQueryCount());
        ontology.put("promptTokens", 0L);
        ontology.put("completionTokens", 0L);
        ontology.put("totalTokens", 0L);
        ontology.put("estimatedCostCny", 0.0);
        ontology.put("avgTokensPerQuery", 0L);

        // 本体管线 Token 成本为 0，节省额 = 传统成本全额
        double savingsCny = traditionalCostRounded;
        long savingsPct = stats.totalTokens() > 0 && traditionalCostRounded > 0
                ? Math.round(savingsCny / traditionalCostRounded * 100)
                : 0L;

        Map<String, Object> result = new LinkedHashMap<>(8);
        result.put("traditional", traditional);
        result.put("ontology", ontology);
        result.put("costSavingsCny", savingsCny);
        result.put("costSavingsPercent", savingsPct + "%");
        result.put("pricingStandard", "DeepSeek V3 (输入 1.0元/M tokens, 输出 2.0元/M tokens)");
        return result;
    }
}
