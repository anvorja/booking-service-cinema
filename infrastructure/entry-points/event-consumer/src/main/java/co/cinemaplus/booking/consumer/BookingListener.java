package co.cinemaplus.booking.consumer;

import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.MovieChange;
import co.cinemaplus.booking.model.purchase.OrderContext;
import co.cinemaplus.booking.model.purchase.PaymentApproval;
import co.cinemaplus.booking.model.purchase.gateways.BookingEvents;
import co.cinemaplus.booking.usecase.cancelpurchase.CancelPurchaseUseCase;
import co.cinemaplus.booking.usecase.confirmpurchase.ConfirmPurchaseUseCase;
import co.cinemaplus.booking.usecase.requestpayment.RequestPaymentUseCase;
import co.cinemaplus.booking.usecase.syncdirectory.SyncDirectoryUseCase;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Lo que anuncian los demás servicios. Procesar dos veces el mismo mensaje no cambia nada. */
@Component
public class BookingListener {
    static final String ID = "booking";
    private static final Logger log = LoggerFactory.getLogger(BookingListener.class);

    private final SyncDirectoryUseCase syncDirectory;
    private final RequestPaymentUseCase requestPayment;
    private final ConfirmPurchaseUseCase confirmPurchase;
    private final CancelPurchaseUseCase cancelPurchase;
    private final BookingEvents events;
    private final EventContracts contracts;
    private final JsonMapper json;

    public BookingListener(SyncDirectoryUseCase syncDirectory, RequestPaymentUseCase requestPayment,
                           ConfirmPurchaseUseCase confirmPurchase, CancelPurchaseUseCase cancelPurchase, BookingEvents events,
                           EventContracts contracts, JsonMapper json) {
        this.syncDirectory = syncDirectory;
        this.requestPayment = requestPayment;
        this.confirmPurchase = confirmPurchase;
        this.cancelPurchase = cancelPurchase;
        this.events = events;
        this.contracts = contracts;
        this.json = json;
    }

    /** Un mensaje que no cumple su schema o no se puede procesar se aparta. Si falla la base o Redis, se vuelve a leer hasta que respondan. */
    @KafkaListener(id = ID, idIsGroup = false, autoStartup = "false", topics = {
        "user.registered", "user.deactivated", "user.reactivated", "movie.created", "movie.updated", "movie.deactivated",
        "inventory.reserved", "inventory.insufficient", "payment.success", "payment.failed"})
    public void on(ConsumerRecord<String, String> message) {
        try {
            handle(message.topic(), contracts.checked(message.topic(), message.value()));
        } catch (TransientDataAccessException | DataAccessResourceFailureException | TransactionException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("Mensaje apartado | topic={} | {}", message.topic(), e.toString());
            events.discarded(message.topic(), message.value(), e.toString());
        }
    }

    private void handle(String topic, JsonNode event) {
        switch (topic) {
            case "user.registered" -> syncDirectory.register(json.treeToValue(event, Buyer.class));
            case "user.deactivated" -> syncDirectory.setBuyerActive(id(event, "user_id"), false);
            case "user.reactivated" -> syncDirectory.setBuyerActive(id(event, "user_id"), true);
            case "movie.created" -> syncDirectory.addMovie(toMovie(event, null));
            case "movie.updated" -> syncDirectory.updateMovie(toMovie(event, activeFlag(event)));
            case "movie.deactivated" -> syncDirectory.updateMovie(toMovie(event, false));
            case "inventory.reserved" -> requestPayment.onInventoryReserved(id(event, "order_id"));
            case "inventory.insufficient" -> cancelPurchase.cancelWithoutInventory(id(event, "order_id"),
                    "Inventario insuficiente para completar la compra.");
            case "payment.success" -> confirmPurchase.confirm(toApproval(event));
            case "payment.failed" -> cancelPurchase.cancel(id(event, "order_id"),
                    event.path("failure_reason").asString("Pago rechazado."));
            default -> throw new IllegalArgumentException(topic);
        }
    }

    private static int id(JsonNode event, String field) {
        return event.required(field).intValue();
    }

    private static Boolean activeFlag(JsonNode event) {
        return event.hasNonNull("is_active") ? event.get("is_active").asBoolean() : null;
    }

    private static MovieChange toMovie(JsonNode event, Boolean active) {
        return new MovieChange(id(event, "movie_id"), event.path("title").asString(null), event.path("genre").asString(null),
                number(event, "duration"), event.path("rating").asString(null),
                event.hasNonNull("price") ? event.get("price").asDouble() : null, number(event, "available_tickets"),
                number(event, "max_capacity"), event.path("poster_url").asString(null), active);
    }

    private static Integer number(JsonNode event, String field) {
        return event.hasNonNull(field) ? event.get(field).asInt() : null;
    }

    private PaymentApproval toApproval(JsonNode event) {
        id(event, "order_id");
        return new PaymentApproval(json.treeToValue(event, OrderContext.class), event.path("transaction_id").asString(null),
                event.path("payment_reference").asString(null), event.path("payment_method_type").asString(null),
                event.path("payment_last_four").asString("****"));
    }
}
