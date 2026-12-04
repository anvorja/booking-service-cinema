package co.cinemaplus.booking.model.purchase;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Una compra. {@code payment} guarda cómo va el pago: lo leen la web y otros servicios. */
public record Purchase(int id, Buyer buyer, Movie movie, Show show, int quantity, double total, PurchaseStatus status,
                       Map<String, Object> payment, List<PriceLine> lines, List<Ticket> tickets, OffsetDateTime createdAt) {

    public boolean is(PurchaseStatus expected) {
        return status == expected;
    }

    public Purchase with(PurchaseStatus newStatus, Map<String, Object> paymentChanges) {
        final Map<String, Object> merged = new LinkedHashMap<>(payment);
        merged.putAll(paymentChanges);
        return new Purchase(id, buyer, movie, show, quantity, total, newStatus, merged, lines, tickets, createdAt);
    }

    public Purchase withDetails(List<PriceLine> newLines, List<Ticket> newTickets) {
        return new Purchase(id, buyer, movie, show, quantity, total, status, payment, newLines, newTickets, createdAt);
    }
}
