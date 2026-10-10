package com.ontoiq.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("LLM 滑动窗口熔断器单元测试")
class LlmCircuitBreakerTest {

    @Test
    @DisplayName("初始状态为 CLOSED 且允许所有请求")
    void initialState_IsClosedAndAllowsRequests() {
        LlmCircuitBreaker cb = new LlmCircuitBreaker(10, 5, 0.5, 1000L);
        assertEquals(LlmCircuitBreaker.State.CLOSED, cb.getState());
        assertTrue(cb.allowRequest());
        assertEquals(0, cb.getFailureCount());
    }

    @Test
    @DisplayName("请求成功后保持 CLOSED 状态")
    void successfulRequests_StayClosed() {
        LlmCircuitBreaker cb = new LlmCircuitBreaker(10, 5, 0.5, 1000L);
        for (int i = 0; i < 10; i++) {
            assertTrue(cb.allowRequest());
            cb.recordSuccess();
        }
        assertEquals(LlmCircuitBreaker.State.CLOSED, cb.getState());
        assertEquals(0, cb.getFailureCount());
        assertEquals(10, cb.getWindowSize());
        assertEquals(0.0, cb.getCurrentFailureRate());
    }

    @Test
    @DisplayName("失败率达到阈值（>=50% 且样本数 >= 5）时熔断器切换为 OPEN 并拒绝请求")
    void failureThresholdReached_OpensCircuit() {
        // windowSize=10, minRequests=5, threshold=0.5, cooldown=1000ms
        LlmCircuitBreaker cb = new LlmCircuitBreaker(10, 5, 0.5, 1000L);

        // 2次成功，3次失败 -> 样本5，失败3 (60% >= 50%) -> 触发 OPEN
        cb.recordSuccess();
        cb.recordSuccess();
        cb.recordFailure();
        cb.recordFailure();
        assertEquals(LlmCircuitBreaker.State.CLOSED, cb.getState()); // 此时失败率 2/4 = 50%, 但样本未满 5

        cb.recordFailure(); // 第5次样本，失败数 3/5 = 60%
        assertEquals(LlmCircuitBreaker.State.OPEN, cb.getState());
        assertFalse(cb.allowRequest()); // OPEN 状态拒绝请求
    }

    @Test
    @DisplayName("冷却期满后转换为 HALF_OPEN，试探成功后恢复 CLOSED")
    void cooldownExpires_HalfOpenRecoversOnSuccess() throws InterruptedException {
        // cooldown 设为 50ms 方便单测快速验证
        LlmCircuitBreaker cb = new LlmCircuitBreaker(5, 3, 0.5, 50L);

        cb.recordFailure();
        cb.recordFailure();
        cb.recordFailure(); // 3/3 失败，触发 OPEN
        assertEquals(LlmCircuitBreaker.State.OPEN, cb.getState());
        assertFalse(cb.allowRequest());

        // 等待冷却期 60ms
        Thread.sleep(60L);
        assertEquals(LlmCircuitBreaker.State.HALF_OPEN, cb.getState());
        assertTrue(cb.allowRequest());

        // 探测成功，应恢复 CLOSED
        cb.recordSuccess();
        assertEquals(LlmCircuitBreaker.State.CLOSED, cb.getState());
        assertEquals(0, cb.getFailureCount());
        assertTrue(cb.allowRequest());
    }

    @Test
    @DisplayName("HALF_OPEN 状态试探失败后重新触发 OPEN 熔断")
    void halfOpen_ProbeFails_ReopensCircuit() throws InterruptedException {
        LlmCircuitBreaker cb = new LlmCircuitBreaker(5, 3, 0.5, 50L);

        cb.recordFailure();
        cb.recordFailure();
        cb.recordFailure();
        assertEquals(LlmCircuitBreaker.State.OPEN, cb.getState());

        Thread.sleep(60L);
        assertEquals(LlmCircuitBreaker.State.HALF_OPEN, cb.getState());
        assertTrue(cb.allowRequest());

        // 探测失败
        cb.recordFailure();
        assertEquals(LlmCircuitBreaker.State.OPEN, cb.getState());
        assertFalse(cb.allowRequest());
    }

    @Test
    @DisplayName("HALF_OPEN 状态仅放行单个探测并发，后续并发调用直接拒绝")
    void halfOpen_OnlyAllowsSingleProbeInFlight() throws InterruptedException {
        LlmCircuitBreaker cb = new LlmCircuitBreaker(5, 3, 0.5, 50L);
        cb.recordFailure();
        cb.recordFailure();
        cb.recordFailure();
        assertEquals(LlmCircuitBreaker.State.OPEN, cb.getState());

        Thread.sleep(60L);
        assertEquals(LlmCircuitBreaker.State.HALF_OPEN, cb.getState());

        // 第一个试探请求被允许通过
        assertTrue(cb.allowRequest(), "首个半开探测请求应放行");
        // 在试探完成前，并发的第二个及后续请求必须被拒绝
        assertFalse(cb.allowRequest(), "试探请求进行中时并发请求应被拒绝");
        assertFalse(cb.allowRequest(), "试探请求进行中时并发请求应被拒绝");

        // 探测成功后恢复 CLOSED，后续请求再次被允许
        cb.recordSuccess();
        assertEquals(LlmCircuitBreaker.State.CLOSED, cb.getState());
        assertTrue(cb.allowRequest());
    }
}
