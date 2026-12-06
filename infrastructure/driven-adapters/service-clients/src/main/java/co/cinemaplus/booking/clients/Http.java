package co.cinemaplus.booking.clients;

import co.cinemaplus.booking.tracing.TraceHeaders;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.stereotype.Component;

/** Llamadas a otros servicios, con la traza en curso (traceparent). Los errores de red se lanzan como IOException. */
@Component
public class Http {
    private static final Duration CONNECT = Duration.ofSeconds(5);
    private static final Duration ANSWER = Duration.ofSeconds(15);

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(CONNECT).build();
    private final TraceHeaders trace;

    public Http(TraceHeaders trace) {
        this.trace = trace;
    }

    HttpResponse<String> get(String url) throws IOException {
        return get(url, ANSWER);
    }

    /** {@code answer}: cuánto esperar la respuesta, como mucho 15 s; quien reintenta pasa lo que le queda de plazo. */
    HttpResponse<String> get(String url, Duration answer) throws IOException {
        return send(HttpRequest.newBuilder(URI.create(url)).GET(), answer);
    }

    HttpResponse<String> post(String url, String body, String internalToken, Duration answer) throws IOException {
        return send(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
                .header("X-Internal-Token", internalToken).POST(HttpRequest.BodyPublishers.ofString(body)), answer);
    }

    private HttpResponse<String> send(HttpRequest.Builder request, Duration answer) throws IOException {
        trace.current().forEach(request::header);
        try {
            final Duration limit = answer.compareTo(ANSWER) < 0 ? answer : ANSWER;
            return client.send(request.timeout(limit).build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Consulta interrumpida", e);
        }
    }
}
