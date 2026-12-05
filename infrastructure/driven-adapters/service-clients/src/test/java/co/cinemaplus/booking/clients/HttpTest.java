package co.cinemaplus.booking.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import co.cinemaplus.booking.tracing.TraceHeaders;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class HttpTest {
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Test
    void callsToOtherServices_shouldCarryTheTrace() throws Exception {
        final AtomicReference<String> received = new AtomicReference<>();
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            received.set(exchange.getRequestHeaders().getFirst("traceparent"));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        final TraceHeaders trace = mock(TraceHeaders.class);
        when(trace.current()).thenReturn(Map.of("traceparent", TRACEPARENT));
        try {
            new Http(trace).get("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/movies/1");
        } finally {
            server.stop(0);
        }

        assertThat(received.get()).isEqualTo(TRACEPARENT);
    }
}
