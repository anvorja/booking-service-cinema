package co.cinemaplus.booking.clients;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Refund;
import co.cinemaplus.booking.model.purchase.gateways.Refunds;
import java.io.IOException;
import java.net.http.HttpResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class PaymentClient implements Refunds {
    private static final Logger log = LoggerFactory.getLogger(PaymentClient.class);
    private static final int OK = 200;
    private static final int FIRST_SERVER_ERROR = 500;

    private final Http http;
    private final PaymentCircuit circuit;
    private final ServiceSettings settings;
    private final JsonMapper json;

    public PaymentClient(Http http, PaymentCircuit circuit, ServiceSettings settings, JsonMapper json) {
        this.http = http;
        this.circuit = circuit;
        this.settings = settings;
        this.json = json;
    }

    @Override
    public Refund request(int orderId) {
        if (circuit.isOpen()) {
            throw unavailable();
        }
        final String body = json.createObjectNode().put("order_id", orderId).toString();
        for (int attempt = 1; ; attempt++) {
            try {
                return read(http.post(settings.paymentUrl() + "/internal/refunds", body, settings.internalToken()), orderId);
            } catch (IOException e) {
                // Solo si no llegó a salir: si payment la recibió, pudo estar anulando el cobro en Wompi.
                if (!Backoff.notSent(e) || attempt == Backoff.ATTEMPTS) {
                    circuit.failed();
                    log.error("payment-service no responde | order_id={} | {}", orderId, e.toString());
                    throw unavailable();
                }
                Backoff.pause(attempt);
            }
        }
    }

    private Refund read(HttpResponse<String> response, int orderId) {
        if (response.statusCode() != OK) {
            if (response.statusCode() >= FIRST_SERVER_ERROR) {
                circuit.failed();
            }
            log.error("Reembolso rechazado | order_id={} | {}", orderId, response.statusCode());
            throw new BookingException(Reason.REFUND_FAILED, "Error procesando el reembolso. Intenta de nuevo.");
        }
        circuit.succeeded();
        final JsonNode refund = json.readTree(response.body());
        return new Refund(refund.path("refund_status").asString(null), refund.path("detail").asString(null));
    }

    private static BookingException unavailable() {
        return new BookingException(Reason.UNAVAILABLE,
                "Servicio de reembolsos no disponible. Intenta de nuevo en unos minutos.");
    }
}
