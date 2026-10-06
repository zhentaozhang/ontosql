package com.ontoiq.risk;

import com.ontoiq.support.RiskFinding;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SynonymEvidenceServiceTest {

    @Test
    void nullJdbcTemplateReturnsEmptyGracefully() {
        SynonymEvidenceService service = new SynonymEvidenceService(null);
        Optional<RiskFinding> result = service.findSynonymEvidence("disease_name", "disease_code", "糖尿病");
        assertFalse(result.isPresent());
    }

    @Test
    void unmappedColumnReturnsEmpty() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        SynonymEvidenceService service = new SynonymEvidenceService(jdbc);
        Optional<RiskFinding> result = service.findSynonymEvidence("unknown_col", "unknown_code", "term");
        assertFalse(result.isPresent());
    }

    @Test
    void validEvidenceProducesDetailedRiskFinding() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        SynonymEvidenceService service = new SynonymEvidenceService(jdbc);

        when(jdbc.queryForObject(contains("COUNT(*) FROM fact_diagnosis WHERE disease_name LIKE ?"), eq(Long.class), eq("%2型糖尿病%")))
                .thenReturn(80L);
        when(jdbc.queryForList(contains("WHERE disease_code IN (SELECT disease_code FROM fact_diagnosis"), eq("%2型糖尿病%")))
                .thenReturn(List.of(Map.of("code", "E11", "cnt", 100L)));
        when(jdbc.queryForObject(contains("COUNT(*) FROM fact_diagnosis WHERE disease_code = ?"), eq(Long.class), eq("E11")))
                .thenReturn(100L);
        when(jdbc.queryForObject(contains("COUNT(DISTINCT disease_name) FROM fact_diagnosis WHERE disease_code = ?"), eq(Integer.class), eq("E11")))
                .thenReturn(4);
        when(jdbc.queryForList(contains("GROUP BY disease_name ORDER BY cnt DESC LIMIT"), eq("E11")))
                .thenReturn(List.of(
                        Map.of("name", "2型糖尿病", "cnt", 80L),
                        Map.of("name", "II型糖尿病", "cnt", 20L)));

        Optional<RiskFinding> findingOpt = service.findSynonymEvidence("disease_name", "disease_code", "2型糖尿病");

        assertTrue(findingOpt.isPresent());
        RiskFinding finding = findingOpt.get();
        assertEquals("SYNONYM_EVIDENCE", finding.getCode());
        assertEquals("high", finding.getLevel());
        assertTrue(finding.getDetail().contains("LIKE '%2型糖尿病%' 实测命中 80 行"));
        assertTrue(finding.getDetail().contains("漏配 20 行"));
        assertEquals(1, finding.getEvidence().size());
        assertTrue(finding.getEvidence().get(0).getResult().contains("2型糖尿病 80 / II型糖尿病 20"));
    }

    @Test
    void emptyDominantReturnsEmpty() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        SynonymEvidenceService service = new SynonymEvidenceService(jdbc);

        when(jdbc.queryForObject(contains("COUNT(*) FROM fact_diagnosis WHERE disease_name LIKE ?"), eq(Long.class), eq("%x%")))
                .thenReturn(0L);
        when(jdbc.queryForList(contains("WHERE disease_code IN"), eq("%x%")))
                .thenReturn(Collections.emptyList());

        Optional<RiskFinding> result = service.findSynonymEvidence("disease_name", "disease_code", "x");
        assertFalse(result.isPresent());
    }

    @Test
    void databaseExceptionHandledGracefully() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        SynonymEvidenceService service = new SynonymEvidenceService(jdbc);

        when(jdbc.queryForObject(any(), eq(Long.class), any()))
                .thenThrow(new RuntimeException("database unavailable"));

        Optional<RiskFinding> result = service.findSynonymEvidence("disease_name", "disease_code", "test");
        assertFalse(result.isPresent());
    }
}
