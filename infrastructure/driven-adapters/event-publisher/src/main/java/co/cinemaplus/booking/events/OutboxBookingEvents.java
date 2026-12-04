package co.cinemaplus.booking.events;

import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.OrderContext;
import co.cinemaplus.booking.model.purchase.PaymentApproval;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.Ticket;
import co.cinemaplus.booking.model.purchase.gateways.BookingEvents;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Traduce los avisos del dominio a los eventos que esperan los demás servicios. */
@Component
public class OutboxBookingEvents implements BookingEvents {
    private static final String ORDER_ID = "order_id";
    private static final String TRANSACTION_ID = "transaction_id";

    private final Outbox outbox;
    private final JsonMapper json;

    public OutboxBookingEvents(Outbox outbox, JsonMapper json) {
        this.outbox = outbox;
        this.json = json;
    }

    @Override
    public void orderCreated(Purchase purchase) {
        final ObjectNode event = json.createObjectNode().put(ORDER_ID, purchase.id()).put("user_id", purchase.buyer().id())
                .put("user_email", purchase.buyer().email()).put("movie_id", purchase.movie().id())
                .put("quantity", purchase.quantity());
        if (purchase.show().id() != null) {
            event.put("showtime_id", purchase.show().id());
        }
        outbox.add("order.created", event);
    }

    @Override
    public void paymentRequested(OrderContext order, OffsetDateTime expiresAt) {
        outbox.add("payment.initiated", json.createObjectNode().put("flow", "wompi").put("amount", order.totalAmount())
                .put("expires_at", expiresAt.toString()).set("order_context", json.valueToTree(order)));
    }

    @Override
    public void inventoryReleased(Purchase purchase) {
        outbox.add("inventory.release", json.createObjectNode().put(ORDER_ID, purchase.id())
                .put("movie_id", purchase.movie().id()).put("quantity", purchase.quantity()));
    }

    @Override
    public void confirmed(PaymentApproval approval) {
        final ObjectNode event = json.valueToTree(approval.order());
        outbox.add("purchase.confirmed", event.put(TRANSACTION_ID, approval.transactionId())
                .put("payment_last_four", approval.lastFour()));
    }

    @Override
    public void refunded(Purchase purchase, OffsetDateTime when) {
        final ObjectNode event = json.createObjectNode().put(ORDER_ID, purchase.id()).put("user_id", purchase.buyer().id())
                .put("user_email", purchase.buyer().email()).put("customer_name", purchase.buyer().fullName())
                .put("movie_id", purchase.movie().id()).put("movie_title", purchase.movie().title())
                .put("quantity", purchase.quantity()).put("total_amount", purchase.total())
                .put("cancelled_at", when.toString()).put("showtime_id", purchase.show().id());
        outbox.add("order.refunded", event.set(TRANSACTION_ID, json.valueToTree(purchase.payment().get(TRANSACTION_ID))));
    }

    @Override
    public void ticketValidated(Ticket ticket, Buyer staff, OffsetDateTime when) {
        outbox.add("ticket.validated", json.createObjectNode().put("ticket_code", ticket.code()).put("seat_number", ticket.seat())
                .put("purchase_id", ticket.purchaseId()).put("scanned_at", when.toString()).put("scanner_id", staff.id())
                .put("scanner_email", staff.email()));
    }

    @Override
    public void discarded(String topic, String message, String error) {
        final ObjectNode event = json.createObjectNode().put("original_topic", topic).put("error", error)
                .put("failed_at", OffsetDateTime.now().toString());
        outbox.add(topic + ".dlq", event.set("original_payload", readable(message)));
    }

    private JsonNode readable(String message) {
        try {
            return json.readTree(message);
        } catch (JacksonException notJson) {
            return json.valueToTree(message);
        }
    }
}
