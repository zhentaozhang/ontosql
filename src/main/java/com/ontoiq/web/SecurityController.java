package com.ontoiq.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 安全辅助端点：前端获取 CSRF 令牌（同时通过 Set-Cookie 下发 XSRF-TOKEN）。
 * 该端点公开访问；令牌本身无鉴权价值，仅用于表单/请求头 CSRF 校验。
 */
@Tag(name = "安全与鉴权辅助", description = "CSRF 令牌获取与防御防护端点")
@RestController
@RequestMapping("/api/security")
public class SecurityController {

    private final CsrfTokenRepository csrfTokenRepository;

    public SecurityController(CsrfTokenRepository csrfTokenRepository) {
        this.csrfTokenRepository = csrfTokenRepository;
    }

    /**
     * GET /api/security/csrf -> {token}
     */
    @Operation(summary = "获取当前会话 CSRF 令牌", description = "返回用于防护跨站请求伪造的 XSRF Token")
    @GetMapping("/csrf")
    public Map<String, String> csrf(HttpServletRequest request, HttpServletResponse response) {
        CsrfToken token = csrfTokenRepository.generateToken(request);
        csrfTokenRepository.saveToken(token, request, response);
        Map<String, String> body = new LinkedHashMap<>(1);
        body.put("token", token.getToken());
        return body;
    }
}