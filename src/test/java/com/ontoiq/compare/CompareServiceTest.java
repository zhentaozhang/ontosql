package com.ontoiq.compare;

import com.ontoiq.ontology.OntologyPipeline;
import com.ontoiq.support.PipelineResult;
import com.ontoiq.support.ServiceBusyException;
import com.ontoiq.tradnl.TraditionalPipeline;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CompareService 过载治理单测：池饱和显式拒绝（503 语义），正常路径双结果并排返回。
 */
class CompareServiceTest {

    @Test
    void normalCompareReturnsBothResults() {
        // 准备：两条管线各返回一个结果
        OntologyPipeline ontology = mock(OntologyPipeline.class);
        PipelineResult o = new PipelineResult();
        o.setEngine("ontology");
        when(ontology.answer(anyString())).thenReturn(o);
        TraditionalPipeline traditional = mock(TraditionalPipeline.class);
        PipelineResult t = new PipelineResult();
        t.setEngine("traditional");
        when(traditional.answer(anyString(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(t);

        // 执行
        CompareService service = new CompareService(ontology, traditional);
        java.util.Map<String, Object> body = service.compare("有多少患者");
        service.shutdown();

        // 断言
        assertEquals("ontology", ((PipelineResult) body.get("ontology")).getEngine());
        assertEquals("traditional", ((PipelineResult) body.get("traditional")).getEngine());
        assertNotNull(body.get("question"));
    }

    @Test
    void compareWithForceMockTrueCallsTraditionalWithForceMock() {
        OntologyPipeline ontology = mock(OntologyPipeline.class);
        when(ontology.answer(anyString())).thenReturn(new PipelineResult());
        TraditionalPipeline traditional = mock(TraditionalPipeline.class);
        when(traditional.answer(anyString(), org.mockito.ArgumentMatchers.eq(true)))
                .thenReturn(new PipelineResult());

        CompareService service = new CompareService(ontology, traditional);
        service.compare("有多少患者", true);
        service.shutdown();

        org.mockito.Mockito.verify(traditional).answer("有多少患者", true);
    }

    @Test
    void saturatedPoolThrowsServiceBusy() throws Exception {
        // 准备：单线程 SynchronousQueue 执行器，先用占位任务占满唯一线程
        CountDownLatch hold = new CountDownLatch(1);
        ExecutorService executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS,
                new SynchronousQueue<>());
        executor.submit(() -> {
            try {
                hold.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        });
        Thread.sleep(100L);
        OntologyPipeline ontology = mock(OntologyPipeline.class);
        TraditionalPipeline traditional = mock(TraditionalPipeline.class);
        CompareService service = new CompareService(ontology, traditional, executor);

        // 执行 + 断言：池满应显式拒绝而非无限排队
        assertThrows(ServiceBusyException.class, () -> service.compare("有多少患者"),
                "池饱和应抛出 ServiceBusyException（映射 503）");
        hold.countDown();
        executor.shutdownNow();
    }

    @Test
    void executorShutdownRejectsNewWork() {
        // 准备：已关闭的执行器
        OntologyPipeline ontology = mock(OntologyPipeline.class);
        TraditionalPipeline traditional = mock(TraditionalPipeline.class);
        CompareService service = new CompareService(ontology, traditional, Executors.newFixedThreadPool(2));
        service.shutdown();

        // 执行 + 断言：拒绝新任务同样转译为服务不可用
        assertThrows(ServiceBusyException.class, () -> service.compare("有多少患者"));
    }

    @Test
    void pipelineExecutionExceptionIsWrappedAndThrown() {
        OntologyPipeline ontology = mock(OntologyPipeline.class);
        when(ontology.answer(anyString())).thenThrow(new RuntimeException("管线内部严重故障"));
        TraditionalPipeline traditional = mock(TraditionalPipeline.class);
        CompareService service = new CompareService(ontology, traditional);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.compare("有多少患者"));
        service.shutdown();

        org.junit.jupiter.api.Assertions.assertTrue(ex.getMessage().contains("对比执行异常"));
    }
}