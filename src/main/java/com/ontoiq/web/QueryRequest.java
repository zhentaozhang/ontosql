package com.ontoiq.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 查询请求体：{"question": "..."}。
 *
 */
@Schema(description = "智能问答请求入参")
public class QueryRequest {

    @Schema(description = "自然语言业务提问", example = "近一个月诊断为2型糖尿病且HbA1c大于7的患者有多少人？", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "question 不能为空")
    @Size(max = 1000, message = "question 长度不能超过 1000 个字符")
    private String question;

    @Schema(description = "是否强制使用 Mock 本地生成器（不消耗真实外部 LLM API Key）", example = "false")
    private Boolean forceMock;

    public String getQuestion() {
        return question;
    }

    public void setQuestion(String question) {
        this.question = question;
    }

    public Boolean getForceMock() {
        return forceMock;
    }

    public void setForceMock(Boolean forceMock) {
        this.forceMock = forceMock;
    }

    @Override
    public String toString() {
        return "QueryRequest{question='" + question + "', forceMock=" + forceMock + "}";
    }
}
