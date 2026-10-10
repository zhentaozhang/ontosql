package com.ontoiq.web;

import com.ontoiq.benchmark.BenchmarkRunner;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 基准端点：运行与查询最近结果。
 *
 */
@Tag(name = "基准评测接口", description = "36 道基准评测题目的全量自动化测试与历史准确率统计（需 ADMIN 权限）")
@RestController
@RequestMapping("/api/benchmark")
public class BenchmarkController {

    private final BenchmarkRunner benchmarkRunner;

    public BenchmarkController(BenchmarkRunner benchmarkRunner) {
        this.benchmarkRunner = benchmarkRunner;
    }

    /**
     * forceMock=true 时传统侧强制 Mock，秒级完成；缺省走真实 LLM（串行，较慢）
     */
    @Operation(summary = "启动基准评测", description = "全量执行基准题目集，对比本体增强与传统 NL2SQL 的正确率与耗时")
    @PostMapping("/run")
    public Map<String, Object> run(@RequestParam(defaultValue = "false") boolean forceMock) {
        return benchmarkRunner.run(forceMock);
    }

    /**
     * 有历史时与 /run 同构（扁平）；无历史时契约要求 {"run": null}
     */
    @Operation(summary = "获取最近一次基准运行记录")
    @GetMapping("/latest")
    public Map<String, Object> latest() {
        Map<String, Object> run = benchmarkRunner.latest();
        if (run != null) {
            return run;
        }
        Map<String, Object> body = new LinkedHashMap<>(2);
        body.put("run", null);
        return body;
    }
}
