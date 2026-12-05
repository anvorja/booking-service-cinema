package co.cinemaplus.booking.tracing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.tracing.CurrentTraceContext;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TraceHeadersTest {
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String TRACEPARENT = "00-" + TRACE_ID + "-00f067aa0ba902b7-01";

    private final Tracer tracer = mock(Tracer.class);
    private final CurrentTraceContext current = mock(CurrentTraceContext.class);
    private final Propagator propagator = mock(Propagator.class);
    private final TraceHeaders trace = new TraceHeaders(tracer, propagator);

    @Test
    void withATraceInProgress_shouldGiveItsHeadersAndId() {
        final TraceContext context = mock(TraceContext.class);
        final Span span = mock(Span.class);
        when(tracer.currentTraceContext()).thenReturn(current);
        when(current.context()).thenReturn(context);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn(TRACE_ID);
        doAnswer(call -> {
            call.<Propagator.Setter<Map<String, String>>>getArgument(2).set(call.getArgument(1), "traceparent", TRACEPARENT);
            return null;
        }).when(propagator).inject(eq(context), any(), any());

        assertThat(trace.current()).containsExactly(Map.entry("traceparent", TRACEPARENT));
        assertThat(trace.traceId()).contains(TRACE_ID);
    }

    @Test
    void withoutATrace_shouldGiveNothing() {
        when(tracer.currentTraceContext()).thenReturn(current);

        assertThat(trace.current()).isEmpty();
        assertThat(trace.traceId()).isEmpty();
    }
}
