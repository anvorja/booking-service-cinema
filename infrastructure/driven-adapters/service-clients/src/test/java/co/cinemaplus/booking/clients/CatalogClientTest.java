package co.cinemaplus.booking.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.tracing.TraceHeaders;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CatalogClientTest {
    private static final String SHOWTIME = "{\"id\": 5, \"show_date\": \"2026-12-24\", \"show_time\": \"20:00\"}";

    private final Deque<Integer> answers = new ArrayDeque<>();
    private final AtomicInteger calls = new AtomicInteger();
    private HttpServer server;

    private volatile long delayMs;

    private CatalogClient catalogAnswering(Integer... codes) throws IOException {
        return catalogAnswering(Backoff.BUDGET, codes);
    }

    private CatalogClient catalogAnswering(Duration budget, Integer... codes) throws IOException {
        answers.addAll(List.of(codes));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            pauseFor(delayMs);
            final int code = answers.isEmpty() ? 200 : answers.poll();
            final byte[] body = SHOWTIME.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        final ServiceSettings settings = new ServiceSettings("http://127.0.0.1:" + server.getAddress().getPort(), 10,
                "http://payment", "interno");
        return new CatalogClient(new Http(mock(TraceHeaders.class)), settings, JsonMapper.shared(), budget);
    }

    private static void pauseFor(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void aStumbleOfCatalog_shouldBeRetried() throws IOException {
        final CatalogClient catalog = catalogAnswering(503, 502, 200);

        assertThat(catalog.findShowtime(1, 5)).isPresent();
        assertThat(calls).hasValue(3);
    }

    @Test
    void catalogStillFailing_shouldBeUnavailableAfterThreeAttempts() throws IOException {
        final CatalogClient catalog = catalogAnswering(503, 503, 503);

        assertThatThrownBy(() -> catalog.findShowtime(1, 5)).isInstanceOf(BookingException.class);
        assertThat(calls).hasValue(Backoff.ATTEMPTS);
    }

    @Test
    void aShowtimeThatDoesNotExist_shouldNotBeRetried() throws IOException {
        final CatalogClient catalog = catalogAnswering(404);

        assertThat(catalog.findShowtime(1, 5)).isEmpty();
        assertThat(calls).hasValue(1);
    }

    @Test
    void aSlowCatalog_shouldNotKeepThePersonWaitingBeyondTheBudget() throws IOException {
        delayMs = 3_000;
        final CatalogClient catalog = catalogAnswering(Duration.ofSeconds(1), 503, 503, 503);
        final long started = System.nanoTime();

        assertThatThrownBy(() -> catalog.findShowtime(1, 5)).isInstanceOf(BookingException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(1_800));
        assertThat(calls).hasValue(1);
    }
}
