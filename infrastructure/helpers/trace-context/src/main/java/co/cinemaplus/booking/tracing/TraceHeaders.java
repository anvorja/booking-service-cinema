package co.cinemaplus.booking.tracing;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * La traza en curso como encabezados W3C (traceparent): para una llamada a otro servicio o para guardarla con un
 * evento de la outbox, que se publica después desde otro hilo.
 */
@Component
public class TraceHeaders {
    private final Tracer tracer;
    private final Propagator propagator;

    public TraceHeaders(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** Vacío si no hay una traza en curso. */
    public Map<String, String> current() {
        final TraceContext context = tracer.currentTraceContext().context();
        final Map<String, String> headers = new LinkedHashMap<>();
        if (context != null) {
            propagator.inject(context, headers, Map::put);
        }
        return headers;
    }

    /** El id de la traza en curso: es el id de la petición que ve el cliente. */
    public Optional<String> traceId() {
        return Optional.ofNullable(tracer.currentSpan()).map(Span::context).map(TraceContext::traceId);
    }
}
