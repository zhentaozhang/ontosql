package com.ontoiq.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.function.Supplier;

/**
 * 站点鉴权：session 表单登录 + CSRF Cookie（SPA 前端友好）+ 角色分级。
 * /api/query 等任意登录用户可访问；/api/ontology/admin/** 与 /api/benchmark/** 需 ROLE_ADMIN。
 * 未登录访问 /api/** 与越权均返回 {code, message} JSON；浏览器页面访问走表单登录重定向。
 * 账户来自 local.yml / 环境变量（SecurityProperties），要求显式配置，缺失则启动失败。
 */
@Configuration
public class SecurityConfig {

    private static final String CODE_UNAUTHORIZED = "A0401";
    private static final String CODE_FORBIDDEN = "A0403";
    private static final String MSG_UNAUTHORIZED = "未登录或会话已过期，请登录后访问";
    private static final String MSG_FORBIDDEN = "无权限访问该资源（需要管理员角色）";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, CsrfTokenRepository csrfTokenRepository)
            throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/benchmark/**", "/api/ontology/admin/**",
                                "/api/meta/llm-cache/**", "/api/meta/tables").hasRole("ADMIN")
                        .requestMatchers("/api/security/csrf", "/actuator/health", "/actuator/health/**",
                                "/actuator/info", "/actuator/prometheus",
                                "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .requestMatchers("/", "/index.html", "/login.html", "/css/**", "/js/**",
                                "/error", "/*.png", "/*.svg", "/*.ico", "/*.jpg", "/*.webp").permitAll()
                        .anyRequest().permitAll())
                .formLogin(form -> form
                        .loginPage("/login.html")
                        .loginProcessingUrl("/login")
                        .defaultSuccessUrl("/", true)
                        .failureUrl("/login.html?error=1"))
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessUrl("/login.html?logout=1"))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler()))
                .exceptionHandling(ex -> ex
                        .defaultAuthenticationEntryPointFor(
                                jsonEntryPoint(401, CODE_UNAUTHORIZED, MSG_UNAUTHORIZED),
                                request -> request.getServletPath().startsWith("/api/"))
                        .accessDeniedHandler(jsonDeniedHandler(CODE_FORBIDDEN, MSG_FORBIDDEN)));
        return http.build();
    }

    /** CSRF 令牌以非 HttpOnly Cookie（XSRF-TOKEN）下发，前端读取后经 X-XSRF-TOKEN 头回传。 */
    @Bean
    public CsrfTokenRepository csrfTokenRepository() {
        return CookieCsrfTokenRepository.withHttpOnlyFalse();
    }

    @Bean
    public UserDetailsService userDetailsService(SecurityProperties properties, PasswordEncoder passwordEncoder) {
        SecurityProperties.validate(properties == null ? null : properties.getUsers());
        return new InMemoryUserDetailsManager(
                properties.getUsers().stream()
                        .map(u -> User.builder()
                                .passwordEncoder(passwordEncoder::encode)
                                .username(u.getUsername())
                                .password(u.getPassword())
                                .roles(u.getRoles().stream()
                                        .map(r -> r.startsWith("ROLE_") ? r.substring(5) : r)
                                        .toArray(String[]::new))
                                .build())
                        .toList());
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /**
     * Spring Security 6 官方 SPA 模式：CSRF 令牌在每个响应写 Cookie，
     * 支持前端 X-XSRF-TOKEN 头与表单 _csrf 参数两种回传。见 Spring Security 参考文档 "How to use Cookies"。
     */
    private static final class SpaCsrfTokenRequestHandler extends CsrfTokenRequestAttributeHandler {
        private final CsrfTokenRequestHandler delegate = new XorCsrfTokenRequestAttributeHandler();

        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response,
                           Supplier<CsrfToken> csrfToken) {
            this.delegate.handle(request, response, csrfToken);
        }

        @Override
        public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
            if (StringUtils.hasText(request.getHeader(csrfToken.getHeaderName()))) {
                return super.resolveCsrfTokenValue(request, csrfToken);
            }
            return this.delegate.resolveCsrfTokenValue(request, csrfToken);
        }
    }

    private static AuthenticationEntryPoint jsonEntryPoint(int status, String code, String message) {
        return (request, response, authException) -> writeJson(response, status, code, message);
    }

    private static AccessDeniedHandler jsonDeniedHandler(String code, String message) {
        return (request, response, accessDeniedException) -> writeJson(response, 403, code, message);
    }

    private static void writeJson(HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }
}