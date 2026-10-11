package com.ontoiq.benchmark;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ontoiq.ontology.OntologyPipeline;
import com.ontoiq.sql.SafeQueryExecutor;
import com.ontoiq.tradnl.TraditionalPipeline;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@DisplayName("BenchmarkRunner 事务可靠性测试")
class BenchmarkRunnerTransactionalTest {

    @Test
    @DisplayName("persist() 会经由 TransactionTemplate 执行事务包装")
    void persist_usesTransactionTemplate() {
        OntologyPipeline pipeline = mock(OntologyPipeline.class);
        TraditionalPipeline tradPipeline = mock(TraditionalPipeline.class);
        SafeQueryExecutor executor = mock(SafeQueryExecutor.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ObjectMapper objectMapper = new ObjectMapper();
        TransactionTemplate transactionTemplate = mock(TransactionTemplate.class);

        when(transactionTemplate.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> callback = inv.getArgument(0);
            return 999L; // 模拟返回生成的 runId
        });

        BenchmarkRunner runner = new BenchmarkRunner(
                pipeline, tradPipeline, executor, jdbcTemplate, objectMapper, transactionTemplate);

        Map<String, Object> summary = Map.of(
                "runMode", "mock",
                "totalCount", 1,
                "ontologyCorrect", 1,
                "traditionalCorrect", 1,
                "ontologyElapsedMs", 100L,
                "traditionalElapsedMs", 100L
        );
        List<BenchmarkRunner.ItemResult> items = List.of(
                new BenchmarkRunner.ItemResult(1, "cat", "q", "1", "sql", "1", true, "sql", "1", true)
        );

        Long runId = runner.persist(summary, items);

        assertEquals(999L, runId);
        verify(transactionTemplate, times(1)).execute(any());
    }
}
