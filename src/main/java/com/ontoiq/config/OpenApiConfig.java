package com.ontoiq.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 3.0 / Swagger UI 元数据配置
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI ontoiqOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("OntoIQ 本体增强智能问数系统 API")
                        .description("基于领域知识本体与传统 NL2SQL 双管线对比的智能问数、评测与知识运维接口")
                        .version("1.0.0")
                        .contact(new Contact().name("OntoIQ Team"))
                        .license(new License().name("Apache 2.0")));
    }
}
