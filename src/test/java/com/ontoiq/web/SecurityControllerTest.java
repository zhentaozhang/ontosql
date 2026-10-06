package com.ontoiq.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("SecurityController 辅助安全端点单测")
class SecurityControllerTest {

    @Test
    @DisplayName("csrf 端点生成、保存并返回 CSRF 令牌字符串")
    void csrf_GeneratesAndSavesToken() {
        CsrfTokenRepository repository = mock(CsrfTokenRepository.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        CsrfToken token = mock(CsrfToken.class);

        when(token.getToken()).thenReturn("sample-csrf-token-123");
        when(repository.generateToken(request)).thenReturn(token);

        SecurityController controller = new SecurityController(repository);
        Map<String, String> body = controller.csrf(request, response);

        assertEquals("sample-csrf-token-123", body.get("token"));
        verify(repository).saveToken(token, request, response);
    }
}
