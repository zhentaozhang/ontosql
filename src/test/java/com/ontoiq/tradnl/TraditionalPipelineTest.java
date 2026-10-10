package com.ontoiq.tradnl;

import com.ontoiq.llm.LlmClient;
import com.ontoiq.llm.MockLlmGenerator;
import com.ontoiq.risk.SqlRiskLinter;
import com.ontoiq.sql.ResultTable;
import com.ontoiq.sql.SafeQueryExecutor;
import com.ontoiq.support.PipelineResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TraditionalPipeline 编排单测：SQL 仅执行一次，生成的执行结果被管线复用。
 */
class TraditionalPipelineTest {

    private TraditionalPipeline pipeline(SafeQueryExecutor executor, MockLlmGenerator mockGenerator) {
        SchemaLoader schemaLoader = mock(SchemaLoader.class);
        when(schemaLoader.loadSchemaColumns()).thenReturn(List.of());
        when(schemaLoader.loadDdl()).thenReturn("CREATE TABLE dim_patient (id INT);");
        when(schemaLoader.businessTables()).thenReturn(List.of());
        SchemaLinker schemaLinker = mock(SchemaLinker.class);
        when(schemaLinker.link(anyString(), any())).thenReturn(new SchemaLinker.LinkResult());
        JoinInferer joinInferer = mock(JoinInferer.class);
        when(joinInferer.infer(any())).thenReturn(List.of());
        LlmClient llmClient = mock(LlmClient.class);
        SqlRiskLinter riskLinter = mock(SqlRiskLinter.class);
        when(riskLinter.lint(anyString(), anyString())).thenReturn(List.of());
        return new TraditionalPipeline(schemaLoader, schemaLinker, joinInferer, llmClient,
                mockGenerator, executor, riskLinter);
    }

    @Test
    void sqlExecutedExactlyOnceAndReused() {
        // 准备：forceMock 走确定性生成，mock 执行器返回两行结果
        SafeQueryExecutor executor = mock(SafeQueryExecutor.class);
        ResultTable table = new ResultTable();
        table.getColumns().add("patient_count");
        table.getRows().add(new ArrayList<>(List.of("12")));
        table.setRowCount(Integer.valueOf(1));
        table.setTruncated(Boolean.FALSE);
        when(executor.execute(anyString())).thenReturn(table);
        MockLlmGenerator mockGenerator = mock(MockLlmGenerator.class);
        when(mockGenerator.generateContent(anyString()))
                .thenReturn("```sql\nSELECT COUNT(*) AS patient_count FROM dim_patient\n```");

        // 执行
        PipelineResult result = pipeline(executor, mockGenerator).answer("有多少患者", true);

        // 断言
        assertEquals("traditional", result.getEngine(), "engine 固定 traditional");
        assertNull(result.getError(), "不应产生管线异常");
        assertEquals("ok", result.getSqlStatus(), "执行成功 sqlStatus=ok");
        assertEquals("12", result.getResult().getRows().get(0).get(0), "结果应来自唯一一次执行");
        verify(executor, times(1)).execute(anyString());
    }

    @Test
    void schemaPruningReducesTablesInPrompt() {
        SafeQueryExecutor executor = mock(SafeQueryExecutor.class);
        ResultTable table = new ResultTable();
        table.setRowCount(0);
        when(executor.execute(anyString())).thenReturn(table);

        SchemaLoader schemaLoader = mock(SchemaLoader.class);
        when(schemaLoader.businessTables()).thenReturn(List.of("dim_patient", "dim_department", "dim_disease"));
        when(schemaLoader.loadSchemaColumns()).thenReturn(List.of());
        when(schemaLoader.loadDdl(any())).thenReturn("CREATE TABLE dim_patient (id INT);");

        SchemaLinker schemaLinker = mock(SchemaLinker.class);
        SchemaLinker.LinkResult linkResult = new SchemaLinker.LinkResult();
        linkResult.getMatches().add(new SchemaLinker.Match("患者", "dim_patient", "patient_id", "col"));
        when(schemaLinker.link(anyString(), any())).thenReturn(linkResult);

        JoinInferer joinInferer = mock(JoinInferer.class);
        when(joinInferer.infer(any())).thenReturn(List.of());

        LlmClient llmClient = mock(LlmClient.class);
        when(llmClient.generate(anyString(), anyString())).thenReturn(
                new LlmClient.GenerationResult("llm", "SELECT * FROM dim_patient", "SELECT * FROM dim_patient",
                        "deepseek-flash", 100, 20, null));

        MockLlmGenerator mockGen = mock(MockLlmGenerator.class);
        SqlRiskLinter riskLinter = mock(SqlRiskLinter.class);
        when(riskLinter.lint(anyString(), anyString())).thenReturn(List.of());

        com.ontoiq.config.LlmProperties properties = new com.ontoiq.config.LlmProperties();
        properties.setSchemaPruningEnabled(true);

        TraditionalPipeline pipeline = new TraditionalPipeline(schemaLoader, schemaLinker, joinInferer,
                llmClient, mockGen, executor, riskLinter, properties);

        PipelineResult res = pipeline.answer("有多少患者", false);

        assertEquals("llm", res.getMode());
        verify(schemaLoader, times(1)).loadDdl(any());
    }
}