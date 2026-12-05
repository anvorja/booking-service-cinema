package co.cinemaplus.booking.reactive;

import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.model.purchase.Showtime;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@Component
public class ReactiveCatalog {
    private static final Duration ANSWER = Duration.ofSeconds(15);

    private final WebClient client;

    public ReactiveCatalog(@Value("${catalog-url}") String url) {
        this.client = WebClient.builder().baseUrl(url + "/api/v1/movies").build();
    }

    Mono<Showtime> findShowtime(int movieId, int showtimeId) {
        return get("/%d/showtimes/%d".formatted(movieId, showtimeId)).map(show -> new Showtime(
                new Show(show.path("id").asInt(), LocalDate.parse(show.path("show_date").asString()), show.path("show_time").asString()),
                show.path("available_tickets").asInt(), show.path("theater_name").asString(null),
                show.path("theater_location").asString(null), show.path("format").asString(null)));
    }

    Mono<Map<String, String>> findSeats(int movieId, int showtimeId) {
        return get("/%d/showtimes/%d/seats".formatted(movieId, showtimeId)).map(map -> map.path("rows").valueStream()
                .flatMap(row -> row.path("seats").valueStream())
                .collect(Collectors.toMap(seat -> seat.path("code").asString(), seat -> seat.path("status").asString())));
    }

    private Mono<JsonNode> get(String path) {
        return client.get().uri(path).exchangeToMono(response -> response.statusCode() == HttpStatus.NOT_FOUND
                ? response.releaseBody().then(Mono.empty()) : response.bodyToMono(JsonNode.class)).timeout(ANSWER);
    }
}
