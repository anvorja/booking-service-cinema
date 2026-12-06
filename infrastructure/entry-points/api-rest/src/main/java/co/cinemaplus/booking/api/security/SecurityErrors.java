package co.cinemaplus.booking.api.security;

import co.cinemaplus.booking.api.ErrorHandler.ErrorBody;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lo que responde Spring Security antes de llegar a un controlador, con el mismo cuerpo de error que el resto del
 * servicio ({@code code} y {@code detail}): sin token o con uno inválido, 401; sin permiso, 403. Si no se pudieron
 * pedir las claves públicas a auth (caído al arrancar), 503 como la versión en Python: no se sabe si el token es bueno.
 */
public class SecurityErrors implements AuthenticationEntryPoint, AccessDeniedHandler, AuthenticationFailureHandler {
    private static final Logger log = LoggerFactory.getLogger(SecurityErrors.class);
    static final ErrorBody UNAUTHORIZED = new ErrorBody("UNAUTHORIZED", "Inicia sesión para continuar.");
    static final ErrorBody FORBIDDEN = new ErrorBody("FORBIDDEN", "No tienes permiso para hacer esto.");
    static final ErrorBody UNAVAILABLE = new ErrorBody("UNAVAILABLE", "No se pudo comprobar la sesión. Intenta de nuevo.");

    /** Pone el estado y la cabecera WWW-Authenticate que pide RFC 6750; el cuerpo lo escribe esta clase. */
    private final AuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
    private final AccessDeniedHandler bearerDenied = new BearerTokenAccessDeniedHandler();

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException error)
            throws IOException, ServletException {
        bearer.commence(request, response, error);
        write(response, UNAUTHORIZED);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException error)
            throws IOException, ServletException {
        bearerDenied.handle(request, response, error);
        write(response, FORBIDDEN);
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                        AuthenticationException error) throws IOException, ServletException {
        if (error instanceof AuthenticationServiceException) {
            log.warn("No se pudo validar el token: {}", error.getMessage());
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            write(response, UNAVAILABLE);
            return;
        }
        commence(request, response, error);
    }

    private static void write(HttpServletResponse response, ErrorBody body) throws IOException {
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(JsonMapper.shared().writeValueAsString(body));
    }
}
