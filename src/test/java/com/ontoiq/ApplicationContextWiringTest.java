package com.ontoiq;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 无数据库依赖的 Spring 上下文装配冒烟测试。
 *
 * 数据源指向不可达端口并关闭 Hikari 快速失败，使应用以「降级为空本体」的方式启动，
 * 用于在本地无 Docker / 无 MySQL 时也能捕获 Bean 装配回归（例如多构造器歧义导致的启动失败）。
 * 真实数据库场景由 Testcontainers 集成测试覆盖。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:mysql://127.0.0.1:1/ontoiq?connectTimeout=500&socketTimeout=500",
                "spring.datasource.username=noop",
                "spring.datasource.password=noop",
                "spring.datasource.hikari.initialization-fail-timeout=-1",
                "spring.datasource.hikari.minimum-idle=0",
                "spring.datasource.hikari.connection-timeout=1000",
                "ONTOIQ_ADMIN_PASSWORD=wiring-test",
                "ontoiq.llm.enabled=false"
        })
class ApplicationContextWiringTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void 无数据库时上下文仍可完成装配并启动() {
        assertThat(context.containsBean("ontologyPipeline")).isTrue();
        assertThat(context.containsBean("traditionalPipeline")).isTrue();
        assertThat(context.containsBean("llmClient")).isTrue();
        assertThat(context.containsBean("llmCircuitBreaker")).isTrue();
        assertThat(context.containsBean("safeQueryExecutor")).isTrue();
    }
}
