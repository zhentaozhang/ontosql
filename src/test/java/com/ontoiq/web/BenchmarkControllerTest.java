package com.ontoiq.web;

import com.ontoiq.benchmark.BenchmarkRunner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("BenchmarkController 基准控制器单测")
class BenchmarkControllerTest {

    @Test
    @DisplayName("run 端点正确透传 forceMock 参数并返回基准摘要")
    void run_DelegatesToBenchmarkRunner() {
        BenchmarkRunner runner = mock(BenchmarkRunner.class);
        BenchmarkController controller = new BenchmarkController(runner);

        Map<String, Object> mockResult = Map.of("runId", 1L, "ontologyAccuracy", 95);
        when(runner.run(true)).thenReturn(mockResult);

        Map<String, Object> resp = controller.run(true);
        assertEquals(1L, resp.get("runId"));
        assertEquals(95, resp.get("ontologyAccuracy"));
        verify(runner).run(true);
    }

    @Test
    @DisplayName("latest 端点无历史时遵守契约返回 run 为 null")
    void latest_WhenNoHistory_ReturnsRunNull() {
        BenchmarkRunner runner = mock(BenchmarkRunner.class);
        BenchmarkController controller = new BenchmarkController(runner);

        when(runner.latest()).thenReturn(null);

        Map<String, Object> resp = controller.latest();
        assertEquals(1, resp.size());
        assertNull(resp.get("run"), "无历史运行记录时必须遵守契约返回 {'run': null}");
    }

    @Test
    @DisplayName("latest 端点有历史时直接返回扁平结果")
    void latest_WhenHasHistory_ReturnsFlatMap() {
        BenchmarkRunner runner = mock(BenchmarkRunner.class);
        BenchmarkController controller = new BenchmarkController(runner);

        Map<String, Object> mockHistory = Map.of("runId", 10L, "runMode", "mock");
        when(runner.latest()).thenReturn(mockHistory);

        Map<String, Object> resp = controller.latest();
        assertEquals(10L, resp.get("runId"));
        assertEquals("mock", resp.get("runMode"));
    }
}
