package co.cinemaplus.booking.clients;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.model.purchase.Showtime;
import co.cinemaplus.booking.model.purchase.gateways.Catalog;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class CatalogClient implements Catalog {
    private static final Logger log = LoggerFactory.getLogger(CatalogClient.class);
    private static final int OK = 200;
    private static final int NOT_FOUND = 404;
    private static final Duration PATIENCE = Duration.ofSeconds(30);
    private static final Duration ANSWER = Duration.ofSeconds(15);

    private final Http http;
    private final ServiceSettings settings;
    private final JsonMapper json;
    private final Semaphore turns;

    private final Duration budget;

    /** Dos constructores: el otro deja a las pruebas acortar el plazo. */
    @Autowired
    public CatalogClient(Http http, ServiceSettings settings, JsonMapper json) {
        this(http, settings, json, Backoff.BUDGET);
    }

    CatalogClient(Http http, ServiceSettings settings, JsonMapper json, Duration budget) {
        this.http = http;
        this.settings = settings;
        this.json = json;
        this.turns = new Semaphore(settings.catalogAtOnce(), true);
        this.budget = budget;
    }

    @Override
    public Optional<Showtime> findShowtime(int movieId, int showtimeId) {
        return get("/%d/showtimes/%d".formatted(movieId, showtimeId)).map(CatalogClient::toShowtime);
    }

    @Override
    public Optional<Integer> findShowtimeId(int movieId, LocalDate date, String time) {
        try {
            return get("/%d/showtimes?start_date=%s&end_date=%s".formatted(movieId, date, date)).stream()
                    .flatMap(JsonNode::valueStream).filter(show -> time.equals(show.path("show_time").asString("")))
                    .map(show -> show.path("id").asInt()).findFirst();
        } catch (BookingException e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Map<String, String>> findSeats(int movieId, int showtimeId) {
        return get("/%d/showtimes/%d/seats".formatted(movieId, showtimeId)).map(map -> map.path("rows").valueStream()
                .flatMap(row -> row.path("seats").valueStream())
                .collect(Collectors.toMap(seat -> seat.path("code").asString(""), seat -> seat.path("status").asString(""))));
    }

    /**
     * Reintenta los fallos de red y los 502, 503 y 504, con espera al azar (Backoff), sin pasar del plazo total:
     * la espera del turno, cada intento y las pausas salen del mismo plazo. Vacío si no existe.
     */
    private Optional<JsonNode> get(String path) {
        final String url = settings.catalogUrl() + "/api/v1/movies" + path;
        final Backoff.Deadline deadline = Backoff.Deadline.after(budget);
        Object failure = "sin tiempo para intentarlo";
        for (int attempt = 1; attempt <= Backoff.ATTEMPTS; attempt++) {
            if (attempt > 1 && !Backoff.pause(attempt - 1, deadline)) {
                break;
            }
            try {
                final HttpResponse<String> response = getInTurn(url, deadline);
                if (!Backoff.RETRY_STATUS.contains(response.statusCode())) {
                    return read(response);
                }
                failure = response.statusCode();
            } catch (IOException e) {
                failure = e;
            }
        }
        throw unavailable(url, failure);
    }

    private HttpResponse<String> getInTurn(String url, Backoff.Deadline deadline) throws IOException {
        if (!waitForTurn(deadline)) {
            throw unavailable(url, "demasiadas consultas en espera");
        }
        try {
            return http.get(url, deadline.cap(ANSWER).orElseThrow(() -> new HttpTimeoutException("sin plazo")));
        } finally {
            turns.release();
        }
    }

    private boolean waitForTurn(Backoff.Deadline deadline) {
        final Optional<Duration> patience = deadline.cap(PATIENCE);
        if (patience.isEmpty()) {
            return false;
        }
        try {
            return turns.tryAcquire(patience.get().toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private Optional<JsonNode> read(HttpResponse<String> response) {
        if (response.statusCode() == NOT_FOUND) {
            return Optional.empty();
        }
        if (response.statusCode() != OK) {
            throw unavailable(response.uri().toString(), response.statusCode());
        }
        return Optional.of(json.readTree(response.body()));
    }

    private static Showtime toShowtime(JsonNode show) {
        final String date = show.path("show_date").asString(null);
        return new Showtime(new Show(show.required("id").asInt(), date == null ? null : LocalDate.parse(date),
                show.path("show_time").asString(null)), show.path("available_tickets").asInt(0),
                show.path("theater_name").asString(null), show.path("theater_location").asString(null),
                show.path("format").asString(null));
    }

    private static BookingException unavailable(String url, Object detail) {
        log.error("catalog-service no responde | {} | {}", url, detail);
        return new BookingException(Reason.UNAVAILABLE, "No se pudo verificar la disponibilidad de la función.");
    }
}
