import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;

/** catalog-service simulado: todas las funciones existen y cada respuesta tarda DEMORA_MS. */
public class Catalog {
    public static void main(String[] args) throws Exception {
        final long delay = Long.parseLong(System.getenv("DEMORA_MS"));
        final HttpServer server = HttpServer.create(new InetSocketAddress(8006), 4096);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            final String path = exchange.getRequestURI().getPath();
            final boolean seats = path.endsWith("/seats"); // sin mapa de sala: cualquier silla existe
            final byte[] body = (seats ? "{}" : """
                    {"id": %s, "show_date": "2099-01-01", "show_time": "19:00", "available_tickets": 100, "capacity": 100,
                     "format": "2d_dubbed", "theater_name": "Chipichape", "theater_location": "Cali"}
                    """.formatted(path.substring(path.lastIndexOf('/') + 1))).getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(seats ? 404 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }
}
