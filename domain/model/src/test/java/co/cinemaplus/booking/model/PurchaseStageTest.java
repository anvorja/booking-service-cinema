package co.cinemaplus.booking.model;

import static co.cinemaplus.booking.model.purchase.PurchaseStage.AWAITING_INVENTORY;
import static co.cinemaplus.booking.model.purchase.PurchaseStage.AWAITING_PAYMENT;
import static co.cinemaplus.booking.model.purchase.PurchaseStage.CANCELLED;
import static co.cinemaplus.booking.model.purchase.PurchaseStage.CONFIRMED;
import static co.cinemaplus.booking.model.purchase.PurchaseStage.REFUNDED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseStage;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.Show;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PurchaseStageTest {
    private static final Map<PurchaseStage, Set<PurchaseStage>> ALLOWED = Map.of(
            AWAITING_INVENTORY, EnumSet.of(AWAITING_PAYMENT, CONFIRMED, CANCELLED),
            AWAITING_PAYMENT, EnumSet.of(AWAITING_PAYMENT, CONFIRMED, CANCELLED),
            CONFIRMED, EnumSet.of(REFUNDED),
            CANCELLED, EnumSet.noneOf(PurchaseStage.class),
            REFUNDED, EnumSet.noneOf(PurchaseStage.class));

    private static Purchase started() {
        return Purchase.start(1, new Buyer(7, "ana@example.com", "Ana", "Pérez", "3001234567", "customer"),
                new Movie(2, "Dune", "Ciencia ficción", 155, "PG-13", 20_000, 50, null), new Show(5, LocalDate.of(2026, 12, 24), "20:00"), 1, 20_000,
                Map.of("payment_method", "wompi"), List.of(), OffsetDateTime.parse("2026-12-04T10:00:00Z"));
    }

    @Test
    @DisplayName("Cada paso solo avanza a los que permite la saga")
    void transitions() {
        for (final PurchaseStage from : PurchaseStage.values()) {
            for (final PurchaseStage to : PurchaseStage.values()) {
                assertEquals(ALLOWED.get(from).contains(to), from.canMoveTo(to), from + " → " + to);
            }
            assertEquals(ALLOWED.get(from).isEmpty(), from.isFinal(), from.name());
        }
    }

    @Test
    @DisplayName("Lee el paso de lo guardado, también lo que escribe la versión en Python")
    void fromStored() {
        assertEquals(AWAITING_INVENTORY, PurchaseStage.of(PurchaseStatus.PENDING, "pending_inventory"));
        assertEquals(AWAITING_INVENTORY, PurchaseStage.of(PurchaseStatus.PENDING, null));
        for (final String waiting : List.of("awaiting_payment_result", "payment_initiated", "payment_retry")) {
            assertEquals(AWAITING_PAYMENT, PurchaseStage.of(PurchaseStatus.PENDING, waiting), waiting);
        }
        assertEquals(CONFIRMED, PurchaseStage.of(PurchaseStatus.CONFIRMED, "approved"));
        assertEquals(CANCELLED, PurchaseStage.of(PurchaseStatus.CANCELLED, "failed"));
        assertEquals(REFUNDED, PurchaseStage.of(PurchaseStatus.REFUNDED, "approved"));
    }

    @Test
    @DisplayName("Se guarda igual que antes: el estado en su columna y el paso en payment_info.status")
    void storedAsBefore() {
        for (final PurchaseStage stage : PurchaseStage.values()) {
            final Object paymentStatus = stage.paymentStatus() == null ? "approved" : stage.paymentStatus();
            assertEquals(stage, PurchaseStage.of(stage.status(), paymentStatus), stage.name());
        }
        assertNull(REFUNDED.paymentStatus());
    }

    @Test
    @DisplayName("Una compra recorre la saga y el reembolso conserva que el pago se aprobó")
    void happyPath() {
        final Purchase started = started();
        assertEquals(AWAITING_INVENTORY, started.stage());
        assertEquals(Map.of("payment_method", "wompi", "status", "pending_inventory"), started.payment());
        final Purchase refunded = started.moveTo(AWAITING_PAYMENT, Map.of())
                .moveTo(AWAITING_PAYMENT, Map.of("payment_attempts", 2))
                .moveTo(CONFIRMED, Map.of())
                .moveTo(REFUNDED, Map.of("refund_status", "voided"));
        assertEquals(REFUNDED, refunded.stage());
        assertTrue(refunded.is(PurchaseStatus.REFUNDED));
        assertEquals("approved", refunded.payment().get("status"));
        assertEquals("voided", refunded.payment().get("refund_status"));
    }

    @Test
    @DisplayName("Un salto que la saga no permite se rechaza y no cambia nada")
    void illegalMove() {
        final Purchase started = started();
        assertThrows(IllegalStateException.class, () -> started.moveTo(REFUNDED, Map.of()));
        final Purchase cancelled = started.moveTo(CANCELLED, Map.of("failure_reason", "sin cupo"));
        assertTrue(cancelled.stage().isFinal());
        assertThrows(IllegalStateException.class, () -> cancelled.moveTo(AWAITING_PAYMENT, Map.of()));
        assertFalse(cancelled.canMoveTo(REFUNDED));
    }

    @Test
    @DisplayName("Anotar algo del pago no cambia el paso, aunque traiga otro status")
    void noteKeepsTheStage() {
        final Purchase cancelled = started().moveTo(CANCELLED, Map.of());
        final Purchase noted = cancelled.note(Map.of("refund_owed", "vencida", "status", "approved"));
        assertEquals(CANCELLED, noted.stage());
        assertEquals("failed", noted.payment().get("status"));
        assertEquals("vencida", noted.payment().get("refund_owed"));
        final Purchase withoutStatus = new Purchase(1, cancelled.buyer(), cancelled.movie(), cancelled.show(), 1, 1,
                PurchaseStatus.PENDING, Map.of(), List.of(), List.of(), cancelled.createdAt()).note(Map.of("status", "x"));
        assertFalse(withoutStatus.payment().containsKey("status"));
    }
}
