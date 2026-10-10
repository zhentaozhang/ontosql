package com.ontoiq.web;

import com.ontoiq.compare.CompareService;
import com.ontoiq.ontology.OntologyPipeline;
import com.ontoiq.support.PipelineResult;
import com.ontoiq.tradnl.TraditionalPipeline;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("QueryController 请求体校验集成单测")
class QueryControllerValidationTest {

    private OntologyPipeline ontologyPipeline;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ontologyPipeline = mock(OntologyPipeline.class);
        TraditionalPipeline traditionalPipeline = mock(TraditionalPipeline.class);
        CompareService compareService = mock(CompareService.class);
        QueryController controller = new QueryController(ontologyPipeline, traditionalPipeline, compareService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("超长 question 返回 400 且 code=A0400")
    void ontology_WhenQuestionTooLong_Returns400() throws Exception {
        String longQuestion = "问".repeat(1001);
        String json = "{\"question\":\"" + longQuestion + "\"}";

        mockMvc.perform(post("/api/query/ontology")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("A0400"));
    }

    @Test
    @DisplayName("畸形 JSON 返回 400 且 code=A0400")
    void ontology_WhenMalformedJson_Returns400() throws Exception {
        mockMvc.perform(post("/api/query/ontology")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("A0400"));
    }

    @Test
    @DisplayName("缺失 question 返回 400")
    void ontology_WhenQuestionMissing_Returns400() throws Exception {
        mockMvc.perform(post("/api/query/ontology")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("合法 question 返回 200")
    void ontology_WhenValidQuestion_Returns200() throws Exception {
        when(ontologyPipeline.answer(anyString())).thenReturn(new PipelineResult());

        mockMvc.perform(post("/api/query/ontology")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"有多少患者\"}"))
                .andExpect(status().isOk());
    }
}
