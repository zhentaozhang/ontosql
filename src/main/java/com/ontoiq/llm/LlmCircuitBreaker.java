package com.ontoiq.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 生产级轻量滑动窗口熔断器（线程安全）。
 * 用于保护上游 LLM 调用，避免在下游接口持续超时、异常或不可用时造成线程阻塞与级联雪崩。
 *
 * 状态机：
 * - CLOSED: 正常工作状态。统计滑动窗口内的调用样本。当样本量达到 minRequests 且失败率 >= failureRateThreshold 时开启熔断（OPEN）。
 * - OPEN: 熔断开启。所有外部请求立即快速失败（直接返回降级 Mock，不发起远程调用）。在经历 openCooldownMs 冷却后进入 HALF_OPEN。
 * - HALF_OPEN: 半开探测。放行一次试探性请求：若成功则重置并恢复 CLOSED；若失败则立即重新转为 OPEN 并刷新冷却时间。
 */
@Component
public class LlmCircuitBreaker {

    private static final Logger log = LoggerFactory.getLogger(LlmCircuitBreaker.class);

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    private final int windowSize;
    private final int minRequests;
    private final double failureRateThreshold;
    private final long openCooldownMs;

    private State state = State.CLOSED;
    private long lastOpenedAt = 0L;
    private boolean halfOpenProbeInFlight = false;
    private final Deque<Boolean> window = new ArrayDeque<>();
    private int failureCount = 0;

    public LlmCircuitBreaker() {
        this(10, 5, 0.5, 15_000L);
    }

    public LlmCircuitBreaker(int windowSize, int minRequests, double failureRateThreshold, long openCooldownMs) {
        this.windowSize = windowSize;
        this.minRequests = minRequests;
        this.failureRateThreshold = failureRateThreshold;
        this.openCooldownMs = openCooldownMs;
    }

    /**
     * 检查当前是否允许发起 LLM 远程调用。
     * @return true 允许发起调用；false 熔断拦截中
     */
    public synchronized boolean allowRequest() {
        if (state == State.CLOSED) {
            return true;
        }
        if (state == State.OPEN) {
            long now = System.currentTimeMillis();
            if (now - lastOpenedAt >= openCooldownMs) {
                log.info("LLM 熔断器冷却期已满（{}ms），状态从 OPEN 转换为 HALF_OPEN 进行单次探测", openCooldownMs);
                state = State.HALF_OPEN;
                halfOpenProbeInFlight = true;
                return true;
            }
            return false;
        }
        // HALF_OPEN: 仅放行 1 个试探请求；在本次试探给出结论前，后续并发请求快速拦截
        if (!halfOpenProbeInFlight) {
            halfOpenProbeInFlight = true;
            return true;
        }
        return false;
    }

    /**
     * 记录一次成功的调用。
     */
    public synchronized void recordSuccess() {
        if (state == State.HALF_OPEN) {
            log.info("LLM 半开探测请求调用成功，熔断器恢复为 CLOSED 状态并重置滑动窗口");
            halfOpenProbeInFlight = false;
            resetInternal(State.CLOSED);
            return;
        }
        if (state == State.CLOSED) {
            addSample(true);
        }
    }

    /**
     * 记录一次失败的调用。
     */
    public synchronized void recordFailure() {
        if (state == State.HALF_OPEN) {
            log.warn("LLM 半开探测请求再次失败，熔断器重新进入 OPEN 状态并重新开始冷却");
            halfOpenProbeInFlight = false;
            state = State.OPEN;
            lastOpenedAt = System.currentTimeMillis();
            return;
        }
        if (state == State.CLOSED) {
            addSample(false);
            if (window.size() >= minRequests) {
                double rate = (double) failureCount / window.size();
                if (rate >= failureRateThreshold) {
                    log.warn("LLM 调用失败率达到 {}%（窗口大小 {}, 失败 {} 次, 阈值 {}%），触发熔断，状态切换为 OPEN（冷却 {}ms）",
                            String.format("%.1f", rate * 100), window.size(), failureCount,
                            String.format("%.1f", failureRateThreshold * 100), openCooldownMs);
                    state = State.OPEN;
                    lastOpenedAt = System.currentTimeMillis();
                }
            }
        }
    }

    private void addSample(boolean success) {
        if (window.size() >= windowSize) {
            boolean removed = window.removeFirst();
            if (!removed) {
                failureCount--;
            }
        }
        window.addLast(success);
        if (!success) {
            failureCount++;
        }
    }

    public synchronized void reset() {
        resetInternal(State.CLOSED);
    }

    private void resetInternal(State newState) {
        this.state = newState;
        this.halfOpenProbeInFlight = false;
        this.window.clear();
        this.failureCount = 0;
        this.lastOpenedAt = 0L;
    }

    public synchronized State getState() {
        if (state == State.OPEN && System.currentTimeMillis() - lastOpenedAt >= openCooldownMs) {
            return State.HALF_OPEN;
        }
        return state;
    }

    public synchronized int getFailureCount() {
        return failureCount;
    }

    public synchronized int getWindowSize() {
        return window.size();
    }

    public synchronized double getCurrentFailureRate() {
        return window.isEmpty() ? 0.0 : (double) failureCount / window.size();
    }
}
