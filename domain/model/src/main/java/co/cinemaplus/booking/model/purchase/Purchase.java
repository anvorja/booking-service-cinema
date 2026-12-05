package co.cinemaplus.booking.model.purchase;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Una compra. {@code payment} guarda cómo va el pago: lo leen la web y otros servicios. En qué paso de la saga va y
 * a cuáles puede pasar lo dice {@link PurchaseStage}.
 */
public record Purchase(int id, Buyer buyer, Movie movie, Show show, int quantity, double total, PurchaseStatus status,
                       Map<String, Object> payment, List<PriceLine> lines, List<Ticket> tickets, OffsetDateTime createdAt) {
    private static final String PAYMENT_STATUS = "status";

    /** Una compra recién creada: espera a que inventory reserve el cupo. */
    public static Purchase start(int id, Buyer buyer, Movie movie, Show show, int quantity, double total,
                                 Map<String, Object> payment, List<PriceLine> lines, OffsetDateTime createdAt) {
        final Map<String, Object> first = new LinkedHashMap<>(payment);
        first.put(PAYMENT_STATUS, PurchaseStage.AWAITING_INVENTORY.paymentStatus());
        return new Purchase(id, buyer, movie, show, quantity, total, PurchaseStage.AWAITING_INVENTORY.status(), first,
                lines, List.of(), createdAt);
    }

    public boolean is(PurchaseStatus expected) {
        return status == expected;
    }

    public PurchaseStage stage() {
        return PurchaseStage.of(status, payment.get(PAYMENT_STATUS));
    }

    public boolean canMoveTo(PurchaseStage next) {
        return stage().canMoveTo(next);
    }

    /** Avanza al paso {@code next}, con lo que se sepa del pago. Lanza si la saga no permite ese paso. */
    public Purchase moveTo(PurchaseStage next, Map<String, Object> paymentChanges) {
        if (!canMoveTo(next)) {
            throw new IllegalStateException("La compra %d no puede pasar de %s a %s".formatted(id, stage(), next));
        }
        final Map<String, Object> merged = new LinkedHashMap<>(payment);
        merged.putAll(paymentChanges);
        if (next.paymentStatus() != null) {
            merged.put(PAYMENT_STATUS, next.paymentStatus());
        }
        return new Purchase(id, buyer, movie, show, quantity, total, next.status(), merged, lines, tickets, createdAt);
    }

    /** Anota algo del pago sin cambiar de paso (una devolución pendiente, por ejemplo). */
    public Purchase note(Map<String, Object> paymentChanges) {
        final Map<String, Object> merged = new LinkedHashMap<>(payment);
        merged.putAll(paymentChanges);
        if (payment.containsKey(PAYMENT_STATUS)) {
            merged.put(PAYMENT_STATUS, payment.get(PAYMENT_STATUS)); // el paso lo cambia solo moveTo
        } else {
            merged.remove(PAYMENT_STATUS);
        }
        return new Purchase(id, buyer, movie, show, quantity, total, status, merged, lines, tickets, createdAt);
    }

    public Purchase withDetails(List<PriceLine> newLines, List<Ticket> newTickets) {
        return new Purchase(id, buyer, movie, show, quantity, total, status, payment, newLines, newTickets, createdAt);
    }
}
