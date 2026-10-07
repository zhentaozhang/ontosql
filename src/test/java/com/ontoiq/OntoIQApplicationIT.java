package com.ontoiq;

import com.ontoiq.compare.CompareService;
import com.ontoiq.ontology.OntologyRepository;
import com.ontoiq.sql.SafeQueryExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.assertNotNull;

@EnabledIf("com.ontoiq.testsupport.DbAvailability#reachable")
@SpringBootTest
@TestPropertySource(properties = {
        "ontoiq.security.users[0].username=admin",
        "ontoiq.security.users[0].password=ontoiq-demo",
        "ontoiq.security.users[0].roles[0]=ROLE_ADMIN",
        "ontoiq.llm.enabled=false"
})
@DisplayName("Spring Boot 完整上下文启动与 Bean 装配集成测试")
class OntoIQApplicationIT {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired(required = false)
    private OntologyRepository ontologyRepository;

    @Autowired(required = false)
    private SafeQueryExecutor safeQueryExecutor;

    @Autowired(required = false)
    private CompareService compareService;

    @Test
    @DisplayName("上下文加载成功且核心业务 Bean 正常注入")
    void contextLoads() {
        assertNotNull(applicationContext, "Spring 应用上下文不能为空");
        assertNotNull(ontologyRepository, "OntologyRepository 必须正常装配并启动加载");
        assertNotNull(safeQueryExecutor, "SafeQueryExecutor 必须装配");
        assertNotNull(compareService, "CompareService 必须装配");
    }
}
