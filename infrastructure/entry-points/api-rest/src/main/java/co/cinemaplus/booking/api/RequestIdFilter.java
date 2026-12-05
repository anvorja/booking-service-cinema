package co.cinemaplus.booking.api;

import co.cinemaplus.booking.tracing.TraceHeaders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Devuelve el id de la traza en X-Request-Id: con él se encuentra la petición en los logs de todos los servicios.
 * Va justo después del filtro que abre la traza y antes de la seguridad, para que también lo lleve un 401.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class RequestIdFilter extends OncePerRequestFilter {
    static final String HEADER = "X-Request-Id";

    private final TraceHeaders trace;

    public RequestIdFilter(TraceHeaders trace) {
        this.trace = trace;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        trace.traceId().ifPresent(id -> response.setHeader(HEADER, id));
        chain.doFilter(request, response);
    }
}
