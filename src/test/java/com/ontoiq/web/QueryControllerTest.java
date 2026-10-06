package com.ontoiq.web;

import com.ontoiq.compare.CompareService;
import com.ontoiq.ontology.OntologyPipeline;
import com.ontoiq.support.PipelineResult;
import com.ontoiq.tradnl.TraditionalPipeline;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("QueryController 控制器参数与委托单测")
class QueryControllerTest {

    private OntologyPipeline ontologyPipeline;
    private TraditionalPipeline traditionalPipeline;
    private CompareService compareService;
    private QueryController controller;

    @BeforeEach
    void setUp() {
        ontologyPipeline = mock(OntologyPipeline.class);
        traditionalPipeline = mock(TraditionalPipeline.class);
        compareService = mock(CompareService.class);
        controller = new QueryController(ontologyPipeline, traditionalPipeline, compareService);
    }

    @Test
    @DisplayName("请求体为 null 时抛出 IllegalArgumentException")
    void endpoints_WhenRequestNull_ThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> controller.ontology(null));
        assertThrows(IllegalArgumentException.class, () -> controller.traditional(null));
        assertThrows(IllegalArgumentException.class, () -> controller.compare(null));
    }

    @Test
    @DisplayName("问题为空白字符时抛出 IllegalArgumentException")
    void endpoints_WhenQuestionBlank_ThrowsIllegalArgument() {
        QueryRequest req = new QueryRequest();
        req.setQuestion("   ");

        assertThrows(IllegalArgumentException.class, () -> controller.ontology(req));
        assertThrows(IllegalArgumentException.class, () -> controller.traditional(req));
        assertThrows(IllegalArgumentException.class, () -> controller.compare(req));
    }

    @Test
    @DisplayName("正常请求透传委托各管线并返回结果")
    void endpoints_WhenValidRequest_DelegatesCorrectly() {
        QueryRequest req = new QueryRequest();
        req.setQuestion("有多少患者");

        PipelineResult ontoResult = new PipelineResult();
        ontoResult.setEngine("ontology");
        when(ontologyPipeline.answer("有多少患者")).thenReturn(ontoResult);

        PipelineResult tradResult = new PipelineResult();
        tradResult.setEngine("traditional");
        when(traditionalPipeline.answer("有多少患者", false)).thenReturn(tradResult);

        Map<String, Object> compareResult = Map.of("question", "有多少患者");
        when(compareService.compare("有多少患者", false)).thenReturn(compareResult);

        assertEquals(ontoResult, controller.ontology(req));
        assertEquals(tradResult, controller.traditional(req));
        assertEquals(compareResult, controller.compare(req));

        verify(ontologyPipeline).answer("有多少患者");
        verify(traditionalPipeline).answer("有多少患者", false);
        verify(compareService).compare("有多少患者", false);
    }

    @Test
    @DisplayName("携带 forceMock=true 时正确传递给传统管线与对比服务")
    void endpoints_WhenForceMockTrue_PassesFlagToServices() {
        QueryRequest req = new QueryRequest();
        req.setQuestion("有多少患者");
        req.setForceMock(true);

        when(traditionalPipeline.answer("有多少患者", true)).thenReturn(new PipelineResult());
        when(compareService.compare("有多少患者", true)).thenReturn(Map.of());

        controller.traditional(req);
        controller.compare(req);

        verify(traditionalPipeline).answer("有多少患者", true);
        verify(compareService).compare("有多少患者", true);
    }
}
