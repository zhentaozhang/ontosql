package com.ontoiq.web;

import com.ontoiq.compare.CompareService;
import com.ontoiq.ontology.OntologyPipeline;
import com.ontoiq.support.PipelineResult;
import com.ontoiq.tradnl.TraditionalPipeline;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 问答端点：本体管线 / 传统管线 / 双管线对比。
 *
 */
@Tag(name = "智能问答接口", description = "支持本体确定性增强管线、传统大模型 NL2SQL 管线及双管线对比执行")
@RestController
@RequestMapping("/api/query")
public class QueryController {

    private final OntologyPipeline ontologyPipeline;
    private final TraditionalPipeline traditionalPipeline;
    private final CompareService compareService;

    public QueryController(OntologyPipeline ontologyPipeline, TraditionalPipeline traditionalPipeline,
                           CompareService compareService) {
        this.ontologyPipeline = ontologyPipeline;
        this.traditionalPipeline = traditionalPipeline;
        this.compareService = compareService;
    }

    @Operation(summary = "本体增强问数", description = "基于本体规则引擎、知识推理与语义路径规划生成并执行 SQL（纯 Java 确定性执行，不调用 LLM）")
    @PostMapping("/ontology")
    public PipelineResult ontology(@Valid @RequestBody QueryRequest request) {
        requireQuestion(request);
        return ontologyPipeline.answer(request.getQuestion());
    }

    @Operation(summary = "传统大模型 NL2SQL", description = "基于表结构模式、列名关联与 DeepSeek 大模型生成 SQL，并通过风险规则检测")
    @PostMapping("/traditional")
    public PipelineResult traditional(@Valid @RequestBody QueryRequest request) {
        requireQuestion(request);
        boolean forceMock = Boolean.TRUE.equals(request.getForceMock());
        return traditionalPipeline.answer(request.getQuestion(), forceMock);
    }

    @Operation(summary = "双管线并行对比问答", description = "同时调用本体增强与传统大模型管线，在同一底层数据源上真实执行并对比结果与性能")
    @PostMapping("/compare")
    public Map<String, Object> compare(@Valid @RequestBody QueryRequest request) {
        requireQuestion(request);
        boolean forceMock = Boolean.TRUE.equals(request.getForceMock());
        return compareService.compare(request.getQuestion(), forceMock);
    }

    private void requireQuestion(QueryRequest request) {
        if (request == null || request.getQuestion() == null || request.getQuestion().isBlank()) {
            throw new IllegalArgumentException("question 不能为空");
        }
    }
}
