package co.cinemaplus.booking.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ServletException;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SecurityErrorsTest {
    private final SecurityErrors errors = new SecurityErrors();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private JsonNode body() throws IOException {
        return JsonMapper.shared().readTree(response.getContentAsString());
    }

    @Test
    void withoutToken_shouldAnswer401WithTheServiceErrorBody() throws IOException, ServletException {
        errors.commence(new MockHttpServletRequest(), response, new InsufficientAuthenticationException("sin token"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).startsWith("Bearer");
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(body().path("code").asString()).isEqualTo("UNAUTHORIZED");
        assertThat(body().path("detail").asString()).isNotBlank();
    }

    @Test
    void anInvalidToken_shouldAnswer401() throws IOException, ServletException {
        errors.onAuthenticationFailure(new MockHttpServletRequest(), response, new InvalidBearerTokenException("vencido"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(body().path("code").asString()).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void withoutPermission_shouldAnswer403WithTheServiceErrorBody() throws IOException, ServletException {
        errors.handle(new MockHttpServletRequest(), response, new AccessDeniedException("no"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(body().path("code").asString()).isEqualTo("FORBIDDEN");
    }

    @Test
    void whenTheKeysCannotBeFetched_shouldAnswer503() throws IOException, ServletException {
        errors.onAuthenticationFailure(new MockHttpServletRequest(), response,
                new AuthenticationServiceException("auth no responde"));

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(body().path("code").asString()).isEqualTo("UNAVAILABLE");
    }
}
