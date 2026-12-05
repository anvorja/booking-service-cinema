package co.cinemaplus.booking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import co.cinemaplus.booking.tracing.TraceHeaders;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {
    private final TraceHeaders trace = mock(TraceHeaders.class);
    private final RequestIdFilter filter = new RequestIdFilter(trace);

    @Test
    void shouldAnswerWithTheTraceId() throws Exception {
        when(trace.traceId()).thenReturn(Optional.of("4bf92f3577b34da6a3ce929d0e0e4736"));
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest(), response, new MockFilterChain());

        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    }

    @Test
    void withoutATrace_shouldAnswerWithoutTheHeader() throws Exception {
        when(trace.traceId()).thenReturn(Optional.empty());
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest(), response, new MockFilterChain());

        assertThat(response.containsHeader(RequestIdFilter.HEADER)).isFalse();
    }
}
