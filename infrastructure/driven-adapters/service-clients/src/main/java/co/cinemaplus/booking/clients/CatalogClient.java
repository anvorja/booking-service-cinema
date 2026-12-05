package co.cinemaplus.booking.clients;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.model.purchase.Showtime;
import co.cinemaplus.booking.model.purchase.gateways.Catalog;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class CatalogClient implements Catalog {
    private static final Logger log = LoggerFactory.getLogger(CatalogClient.class);
    private static final int OK = 200;
    private static final int NOT_FOUND = 404;
    private static final int ATTEMPTS = 3;
    private static final long FIRST_PAUSE_MS = 500;
    /** Consultas a la vez desde cada copia. Sin límite, un estreno satura a catalog y deja de responder a todos. */
    private static final int AT_ONCE = 10;
    private static final long PATIENCE_SECONDS = 30;

    private final Http http;
    private final ServiceSettings settings;
    private final JsonMapper json;
    private final Semaphore turns = new Semaphore(AT_ONCE, true);

    public CatalogClient(Http http, ServiceSettings settings, JsonMapper json) {
        this.http = http;
        this.settings = settings;
        this.json = json;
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

    /** Reintenta solo los fallos de red. Vacío si no existe. */
    private Optional<JsonNode> get(String path) {
        final String url = settings.catalogUrl() + "/api/v1/movies" + path;
        IOException failure = null;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            try {
                return read(getInTurn(url));
            } catch (IOException e) {
                failure = e;
                pause(FIRST_PAUSE_MS << attempt);
            }
        }
        throw unavailable(url, failure);
    }

    private HttpResponse<String> getInTurn(String url) throws IOException {
        if (!waitForTurn()) {
            throw unavailable(url, "demasiadas consultas en espera");
        }
        try {
            return http.get(url);
        } finally {
            turns.release();
        }
    }

    private boolean waitForTurn() {
        try {
            return turns.tryAcquire(PATIENCE_SECONDS, TimeUnit.SECONDS);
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

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
