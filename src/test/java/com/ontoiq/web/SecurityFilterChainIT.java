package com.ontoiq.web;

import com.ontoiq.testsupport.MySqlContainerBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability(metrics = true)
@TestPropertySource(properties = {
        "ontoiq.security.users[0].username=admin",
        "ontoiq.security.users[0].password=ontoiq-demo",
        "ontoiq.security.users[0].roles[0]=ROLE_ADMIN",
        "ontoiq.llm.enabled=false"
})
@DisplayName("Spring Security 安全过滤链与 RBAC 鉴权集成测试")
class SecurityFilterChainIT extends MySqlContainerBase {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("未登录访问受保护 API 返回 401 JSON 且错误码为 A0401")
    void unauthenticatedApiAccess_Returns401Json() throws Exception {
        mockMvc.perform(post("/api/query/compare")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"糖尿病\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("A0401"))
                .andExpect(jsonPath("$.message").value("未登录或会话已过期，请登录后访问"));
    }

    @Test
    @DisplayName("公开端点 /api/security/csrf 允许匿名访问并返回令牌")
    void csrfEndpoint_IsPublic() throws Exception {
        mockMvc.perform(get("/api/security/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    @DisplayName("探活端点 /actuator/health 允许匿名访问并返回状态")
    void healthEndpoint_IsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").isNotEmpty());
    }

    @Test
    @WithMockUser(username = "normal_user", roles = {"USER"})
    @DisplayName("普通用户越权访问管理端点返回 403 JSON 且错误码为 A0403")
    void regularUserAccessAdmin_Returns403Json() throws Exception {
        mockMvc.perform(get("/api/ontology/admin/changes"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("A0403"))
                .andExpect(jsonPath("$.message").value("无权限访问该资源（需要管理员角色）"));
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    @DisplayName("管理员角色访问管理端点正常放行")
    void adminUserAccessAdmin_IsAllowed() throws Exception {
        mockMvc.perform(get("/api/ontology/admin/changes"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    @DisplayName("POST 请求未带 CSRF 令牌时被拦截")
    void postWithoutCsrf_IsRejected() throws Exception {
        mockMvc.perform(post("/api/ontology/admin/reload"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "normal_user", roles = {"USER"})
    @DisplayName("普通用户越权清空 LLM 缓存返回 403 JSON 且错误码为 A0403")
    void regularUserClearLlmCache_Returns403Json() throws Exception {
        mockMvc.perform(post("/api/meta/llm-cache/clear").with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("A0403"))
                .andExpect(jsonPath("$.message").value("无权限访问该资源（需要管理员角色）"));
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    @DisplayName("管理员角色清空 LLM 缓存正常放行")
    void adminUserClearLlmCache_IsAllowed() throws Exception {
        mockMvc.perform(post("/api/meta/llm-cache/clear").with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(username = "normal_user", roles = {"USER"})
    @DisplayName("普通用户越权访问数据表字典返回 403 JSON 且错误码为 A0403")
    void regularUserAccessMetaTables_Returns403Json() throws Exception {
        mockMvc.perform(get("/api/meta/tables"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("A0403"))
                .andExpect(jsonPath("$.message").value("无权限访问该资源（需要管理员角色）"));
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    @DisplayName("管理员角色访问数据表字典正常放行")
    void adminUserAccessMetaTables_IsAllowed() throws Exception {
        mockMvc.perform(get("/api/meta/tables"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("OpenAPI 文档与 Swagger UI 允许公开访问")
    void openApiEndpoints_ArePublic() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").isNotEmpty())
                .andExpect(jsonPath("$.info.title").value("OntoIQ 本体增强智能问数系统 API"));
    }

    @Test
    @DisplayName("Prometheus 监控端点 /actuator/prometheus 允许匿名采集访问")
    void prometheusEndpoint_IsPublic() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("jvm_")));
    }
}
