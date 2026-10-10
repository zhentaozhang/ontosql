package com.ontoiq.compare;

import com.ontoiq.ontology.OntologyPipeline;
import com.ontoiq.support.PipelineResult;
import com.ontoiq.support.ServiceBusyException;
import com.ontoiq.tradnl.TraditionalPipeline;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 对比编排：同一问题并行送入两条管线，结果并排返回。
 * 线程池按《Java开发手册》手动创建并命名线程。
 *
 */
@Service
public class CompareService {

    private static final Logger log = LoggerFactory.getLogger(CompareService.class);

    private static final int CORE_POOL_SIZE = 8;
    private static final int MAX_POOL_SIZE = 16;
    private static final int QUEUE_CAPACITY = 64;
    private static final long KEEP_ALIVE_SECONDS = 60L;
    /** 双管线整体执行上限；超时即取消任务并报 503（B0503） */
    private static final long PIPELINE_TIMEOUT_SECONDS = 120L;

    private final OntologyPipeline ontologyPipeline;
    private final TraditionalPipeline traditionalPipeline;
    private final ExecutorService executor;

    @Autowired
    public CompareService(OntologyPipeline ontologyPipeline, TraditionalPipeline traditionalPipeline) {
        this(ontologyPipeline, traditionalPipeline,
                new ThreadPoolExecutor(CORE_POOL_SIZE, MAX_POOL_SIZE, KEEP_ALIVE_SECONDS, TimeUnit.SECONDS,
                        new LinkedBlockingQueue<>(QUEUE_CAPACITY), new NamedThreadFactory()));
    }

    /** 测试注入用：允许传入自建执行器验证过载/超时语义。 */
    CompareService(OntologyPipeline ontologyPipeline, TraditionalPipeline traditionalPipeline,
                   ExecutorService executor) {
        this.ontologyPipeline = ontologyPipeline;
        this.traditionalPipeline = traditionalPipeline;
        this.executor = executor;
    }

    /** 双管线并行执行；默认走正常管线配置。 */
    public Map<String, Object> compare(String question) {
        return compare(question, false);
    }

    /** 双管线并行执行；支持 forceMock 强制走确定性 Mock 生成器；池满即拒（503），整体超时即取消并报 503。 */
    public Map<String, Object> compare(String question, boolean forceMock) {
        List<Future<PipelineResult>> futures;
        try {
            futures = executor.invokeAll(
                    List.of(
                            withTraceContext(() -> ontologyPipeline.answer(question)),
                            withTraceContext(() -> traditionalPipeline.answer(question, forceMock))),
                    PIPELINE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            log.warn("对比服务已饱和，拒绝新请求: {}", e.getMessage());
            throw new ServiceBusyException("对比服务繁忙，请稍后重试");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("对比执行被中断", e);
        }
        if (futures.get(0).isCancelled() || futures.get(1).isCancelled()) {
            log.warn("对比执行超过 {}s 未完成，已取消双管线任务", PIPELINE_TIMEOUT_SECONDS);
            throw new ServiceBusyException("对比执行超时（" + PIPELINE_TIMEOUT_SECONDS + "s），请稍后重试");
        }
        PipelineResult ontology;
        PipelineResult traditional;
        try {
            ontology = futures.get(0).get();
            traditional = futures.get(1).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("对比执行被中断", e);
        } catch (ExecutionException e) {
            log.error("对比执行异常", e.getCause());
            throw new IllegalStateException("对比执行异常: " + e.getCause().getMessage(), e.getCause());
        }
        Map<String, Object> body = new LinkedHashMap<>(4);
        body.put("question", question);
        body.put("ontology", ontology);
        body.put("traditional", traditional);
        return body;
    }

    /** 工作线程 MDC 透传：快照提交线程的 traceId，任务体首行恢复，finally 清理。 */
    private static <T> Callable<T> withTraceContext(Callable<T> task) {
        String traceId = MDC.get("traceId");
        return () -> {
            if (traceId != null) {
                MDC.put("traceId", traceId);
            }
            try {
                return task.call();
            } finally {
                if (traceId != null) {
                    MDC.remove("traceId");
                }
            }
        };
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                log.warn("CompareService 线程池未在 5s 内终止，发起强制关闭");
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            log.warn("CompareService 线程池关闭被中断，强制关闭");
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /** 命名线程工厂：compare-pipeline-1 / compare-pipeline-2 */
    private static final class NamedThreadFactory implements ThreadFactory {
        private final AtomicInteger index = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "compare-pipeline-" + index.getAndIncrement());
            thread.setDaemon(false);
            return thread;
        }
    }
}
