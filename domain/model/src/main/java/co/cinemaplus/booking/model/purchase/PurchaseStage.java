package co.cinemaplus.booking.model.purchase;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * En qué paso de la saga va una compra y a cuáles puede pasar. Es la única regla de transiciones: los casos de uso
 * preguntan {@link #canMoveTo} en vez de comparar estados por su cuenta.
 *
 * <pre>
 *          ┌──────────────pagó (excepcional, ver abajo)─────────┐
 *          │                                                     ▼
 *   AWAITING_INVENTORY ──reservó──▶ AWAITING_PAYMENT ──pagó──▶ CONFIRMED ──reembolso──▶ REFUNDED
 *          │                          │   ▲  │
 *          │                          │   └──┘ otro intento de cobro
 *          └──sin cupo, vencida───────┴──rechazado, vencido──▶ CANCELLED
 * </pre>
 *
 * Un pago que llega con la compra aún esperando a inventory no debería ocurrir (el cobro se pide y el paso cambia en
 * la misma transacción), pero si ocurre la persona ya pagó: se confirma en vez de devolverle el dinero, como antes.
 *
 * Se guarda como antes, para que la versión en Python lea y escriba lo mismo: {@link #status()} en la columna
 * {@code status} y {@link #paymentStatus()} en {@code payment_info.status}.
 */
public enum PurchaseStage {
    AWAITING_INVENTORY(PurchaseStatus.PENDING, "pending_inventory"),
    AWAITING_PAYMENT(PurchaseStatus.PENDING, "awaiting_payment_result"),
    CONFIRMED(PurchaseStatus.CONFIRMED, "approved"),
    CANCELLED(PurchaseStatus.CANCELLED, "failed"),
    /** El reembolso no cambia {@code payment_info.status}: el pago sí se aprobó; lo nuevo va en {@code refund_status}. */
    REFUNDED(PurchaseStatus.REFUNDED, null);

    /** Lo que escribió una versión anterior mientras esperaba el resultado del cobro. */
    private static final Set<String> WAITING_FOR_PAYMENT = Set.of("awaiting_payment_result", "payment_initiated",
            "payment_retry");

    private static final Map<PurchaseStage, Set<PurchaseStage>> NEXT = Map.of(
            AWAITING_INVENTORY, EnumSet.of(AWAITING_PAYMENT, CONFIRMED, CANCELLED),
            AWAITING_PAYMENT, EnumSet.of(AWAITING_PAYMENT, CONFIRMED, CANCELLED),
            CONFIRMED, EnumSet.of(REFUNDED),
            CANCELLED, EnumSet.noneOf(PurchaseStage.class),
            REFUNDED, EnumSet.noneOf(PurchaseStage.class));

    private final PurchaseStatus status;
    private final String paymentStatus;

    PurchaseStage(PurchaseStatus status, String paymentStatus) {
        this.status = status;
        this.paymentStatus = paymentStatus;
    }

    /** El paso de una compra guardada. */
    public static PurchaseStage of(PurchaseStatus status, Object paymentStatus) {
        return switch (status) {
            case PENDING -> paymentStatus != null && WAITING_FOR_PAYMENT.contains(paymentStatus)
                    ? AWAITING_PAYMENT : AWAITING_INVENTORY;
            case CONFIRMED -> CONFIRMED;
            case CANCELLED -> CANCELLED;
            case REFUNDED -> REFUNDED;
        };
    }

    public boolean canMoveTo(PurchaseStage next) {
        return NEXT.get(this).contains(next);
    }

    /** Ya no avanza: no queda nada por esperar ni por compensar. */
    public boolean isFinal() {
        return NEXT.get(this).isEmpty();
    }

    public PurchaseStatus status() {
        return status;
    }

    /** Lo que se escribe en {@code payment_info.status} al llegar aquí; null si no cambia. */
    public String paymentStatus() {
        return paymentStatus;
    }
}
