package com.ontoiq.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * OntoIQ 核心业务与性能白盒指标埋点（Micrometer Prometheus 适配）。
 * 指标清单：
 * 1. ontoiq_query_duration_seconds: 问数管线响应延迟分布（Timer，tags: engine, status）
 * 2. ontoiq_llm_tokens_total: 大模型 Token 消耗累计（Counter，tags: type=prompt/completion）
 * 3. ontoiq_safe_query_interceptions_total: 安全执行器拦截越权/高危语句计数（Counter，tags: reason）
 * 4. ontoiq_cache_hits_total: 双级缓存命中计数（Counter，tags: level=l1/l2）
 * 5. ontoiq_ontology_queries_total: 本体增强管线查询执行次数（Counter）
 */
@Component
public class OntoIqMetrics {

    private final MeterRegistry registry;

    private final Counter promptTokensCounter;
    private final Counter completionTokensCounter;
    private final Counter cacheL1HitsCounter;
    private final Counter cacheL2HitsCounter;
    private final Counter ontologyQueriesCounter;

    /** 本体管线执行计数（registry 为 null 时仍可用，Micrometer 计数器同步累加） */
    private final AtomicLong ontologyQueryTotal = new AtomicLong();

    public OntoIqMetrics(MeterRegistry registry) {
        this.registry = registry;
        if (registry == null) {
            this.promptTokensCounter = null;
            this.completionTokensCounter = null;
            this.cacheL1HitsCounter = null;
            this.cacheL2HitsCounter = null;
            this.ontologyQueriesCounter = null;
            return;
        }
        this.promptTokensCounter = Counter.builder("ontoiq_llm_tokens_total")
                .description("大模型 Prompt Token 累计消耗")
                .tag("type", "prompt")
                .register(registry);
        this.completionTokensCounter = Counter.builder("ontoiq_llm_tokens_total")
                .description("大模型 Completion Token 累计消耗")
                .tag("type", "completion")
                .register(registry);
        this.cacheL1HitsCounter = Counter.builder("ontoiq_cache_hits_total")
                .description("L1 本地内存缓存命中次数")
                .tag("level", "l1")
                .register(registry);
        this.cacheL2HitsCounter = Counter.builder("ontoiq_cache_hits_total")
                .description("L2 数据库缓存命中次数")
                .tag("level", "l2")
                .register(registry);
        this.ontologyQueriesCounter = Counter.builder("ontoiq_ontology_queries_total")
                .description("本体增强管线查询执行次数")
                .register(registry);
    }

    /** 记录管线执行耗时 */
    public void recordQueryDuration(String engine, String status, long durationNanos) {
        Timer.builder("ontoiq_query_duration_seconds")
                .description("问数管线端到端执行耗时分布")
                .tag("engine", engine != null ? engine : "unknown")
                .tag("status", status != null ? status : "ok")
                .register(registry)
                .record(durationNanos, TimeUnit.NANOSECONDS);
    }

    /** 记录 LLM Token 消耗 */
    public void recordLlmTokens(int promptTokens, int completionTokens) {
        if (promptTokens > 0) {
            promptTokensCounter.increment(promptTokens);
        }
        if (completionTokens > 0) {
            completionTokensCounter.increment(completionTokens);
        }
    }

    /** 记录安全查询拦截 */
    public void recordSafeQueryInterception(String reason) {
        Counter.builder("ontoiq_safe_query_interceptions_total")
                .description("安全执行器高危/违规查询拦截次数")
                .tag("reason", reason != null ? reason : "unknown")
                .register(registry)
                .increment();
    }

    /** 记录缓存命中 */
    public void recordCacheHit(String level) {
        if ("l1".equalsIgnoreCase(level)) {
            cacheL1HitsCounter.increment();
        } else if ("l2".equalsIgnoreCase(level)) {
            cacheL2HitsCounter.increment();
        }
    }

    /** 记录一次本体管线查询执行 */
    public void recordOntologyQuery() {
        ontologyQueryTotal.incrementAndGet();
        if (ontologyQueriesCounter != null) {
            ontologyQueriesCounter.increment();
        }
    }

    /** 本体管线累计查询执行次数 */
    public double ontologyQueryCount() {
        return ontologyQueryTotal.get();
    }

    public MeterRegistry getRegistry() {
        return registry;
    }
}
