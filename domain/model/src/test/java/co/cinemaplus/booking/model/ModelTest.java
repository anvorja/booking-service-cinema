package co.cinemaplus.booking.model;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.cinemaplus.booking.model.exceptions.DomainException;
import co.cinemaplus.booking.model.exceptions.InvalidRequestException;
import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Cart;
import co.cinemaplus.booking.model.purchase.Checkout;
import co.cinemaplus.booking.model.purchase.CheckoutPolicy;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.OrderContext;
import co.cinemaplus.booking.model.purchase.PriceLine;
import co.cinemaplus.booking.model.purchase.PricePolicy;
import co.cinemaplus.booking.model.purchase.Product;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseFilter;
import co.cinemaplus.booking.model.purchase.PurchaseStage;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.Refund;
import co.cinemaplus.booking.model.purchase.SeatQuery;
import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.model.purchase.Showtime;
import co.cinemaplus.booking.model.purchase.Ticket;
import co.cinemaplus.booking.model.purchase.TicketSlip;
import co.cinemaplus.booking.model.purchase.TicketStatus;
import co.cinemaplus.booking.model.sales.MovieSales;
import co.cinemaplus.booking.model.sales.PeriodSales;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ModelTest {
    private static final Show SHOW = new Show(5, LocalDate.of(2026, 12, 10), "19:00");
    private static final Movie MOVIE = new Movie(2, "Los Domingos", "Familia", 150, "PG", 20_000, 90, null);
    private static final Buyer ANA = new Buyer(7, "ana@example.com", "Ana", "Ruiz", "300", "customer");
    private static final PricePolicy PRICES = new PricePolicy(5_700, Set.of("K"), 4_800);

    private static Cart cart(int quantity, String time, List<String> seats, Map<String, Integer> food) {
        return new Cart(2, quantity, new Show(null, null, time), seats, food);
    }

    private static int total(List<PriceLine> lines) {
        return lines.stream().mapToInt(PriceLine::total).sum();
    }

    private static Purchase purchase() {
        return new Purchase(1, ANA, MOVIE, SHOW, 1, 20_000, PurchaseStatus.PENDING, Map.of("status", "pending_inventory"), List.of(),
                List.of(), OffsetDateTime.parse("2026-12-04T10:00:00Z"));
    }

    @Test
    @DisplayName("Sin sillas todas las boletas son General; las filas preferenciales pagan recargo")
    void ticketPrices() {
        assertEquals(40_000, total(PRICES.quote(MOVIE, cart(2, null, List.of(), Map.of()), Map.of())));
        assertEquals(45_700, total(PRICES.quote(MOVIE, cart(2, null, List.of("A1", "K1"), Map.of()), Map.of())));
    }

    @Test
    @DisplayName("Con comida se suma un solo valor por servicio, si lo hay")
    void foodPrices() {
        final Map<Product, Integer> food = Map.of(new Product("f1", "Confitería", "Combo", "", 10_000), 2);
        final Cart cart = cart(1, null, List.of(), Map.of("f1", 2));
        assertEquals(44_800, total(PRICES.quote(MOVIE, cart, food)));
        assertEquals(40_000, total(new PricePolicy(0, Set.of(), 0).quote(MOVIE, cart, food)));
    }

    @Test
    @DisplayName("Se rechazan los carritos mal formados")
    void invalidCarts() {
        final List<Runnable> invalid = List.of(
                () -> new Cart(0, 1, SHOW, List.of(), Map.of()),
                () -> new Cart(2, 1, new Show(0, null, null), List.of(), Map.of()),
                () -> cart(0, null, List.of(), Map.of()),
                () -> cart(11, null, List.of(), Map.of()),
                () -> cart(1, "25:00", List.of(), Map.of()),
                () -> cart(1, null, List.of("A1", "A2"), Map.of()),
                () -> cart(1, null, List.of("zz"), Map.of()),
                () -> cart(2, null, List.of("A1", "A1"), Map.of()),
                () -> cart(1, null, List.of(), Map.of("f1", 0)),
                () -> cart(1, null, List.of(), Map.of("f1", 21)),
                () -> cart(1, null, List.of(), tooManyProducts()));
        invalid.forEach(cart -> assertEquals(InvalidRequestException.CODE, assertThrows(DomainException.class, cart::run).getCode()));
        assertDoesNotThrow(() -> new Cart(2, 1, SHOW, List.of("A1"), Map.of("f1", 1)));
    }

    private static Map<String, Integer> tooManyProducts() {
        final Map<String, Integer> food = new java.util.HashMap<>();
        Collections.nCopies(31, 1).forEach(one -> food.put("f" + food.size(), one));
        return food;
    }

    @Test
    @DisplayName("La hora es la de los cines en Colombia; sin hora legible se toma el final del día")
    void showStart() {
        final OffsetDateTime seven = OffsetDateTime.parse("2026-12-11T00:00:00Z");
        assertTrue(SHOW.startsBefore(seven));
        assertFalse(SHOW.startsBefore(seven.minusMinutes(1)));
        assertTrue(new Show(5, SHOW.date(), "9:30").startsBefore(OffsetDateTime.parse("2026-12-10T14:30:00Z")));
        assertFalse(new Show(5, SHOW.date(), null).startsBefore(seven));
        assertFalse(new Show(5, SHOW.date(), "tarde").startsBefore(seven));
        assertFalse(new Show(5, null, "19:00").startsBefore(seven));
    }

    @Test
    @DisplayName("El contexto de la compra lleva lo que necesitan los demás servicios")
    void orderContext() {
        final List<TicketSlip> slips = List.of(TicketSlip.of("CINE-1", "A1"), TicketSlip.withoutSeat("CINE-2", 1));
        final OrderContext full = OrderContext.of(purchase(), new Showtime(SHOW, 10, "Chipichape", "Cali", "2d"), slips);
        assertEquals(List.of("Ana Ruiz", "Chipichape", "Cali", "2d"),
                List.of(full.customerName(), full.theaterName(), full.theaterLocation(), full.showFormat()));
        assertEquals(List.of("A1"), full.seats());
        assertEquals(null, OrderContext.of(purchase(), null, slips).theaterName());
    }

    @Test
    @DisplayName("El enlace de pago vence a la misma hora en todos los intentos")
    void checkoutAttempts() {
        final OffsetDateTime now = OffsetDateTime.parse("2026-12-04T10:00:00Z");
        final Checkout start = Checkout.start(OrderContext.of(purchase(), null, List.of()), now);
        assertFalse(start.wasTriedWithin(Duration.ofMinutes(1), now));
        final Checkout tried = start.attempt(Checkout.State.AWAITING_PAYMENT_RESULT, now, now.plusMinutes(10));
        assertEquals(1, tried.attempts());
        assertTrue(tried.wasTriedWithin(Duration.ofMinutes(1), now.plusSeconds(59)));
        assertFalse(tried.wasTriedWithin(Duration.ofMinutes(1), now.plusSeconds(60)));
    }

    @Test
    @DisplayName("Las sillas y el estado del cobro duran más que el plazo para pagar")
    void checkoutTimes() {
        final CheckoutPolicy policy = new CheckoutPolicy(Duration.ofMinutes(1), 3, Duration.ofMinutes(2), Duration.ofMinutes(10),
                Duration.ofMinutes(15));
        assertEquals(Duration.ofMinutes(14), policy.seatHold());
        assertEquals(Duration.ofMinutes(34), policy.checkoutMemory());
    }

    @Test
    @DisplayName("Cambiar de paso conserva lo que ya se sabía del pago y anota el paso nuevo")
    void purchaseChanges() {
        final Purchase confirmed = purchase().moveTo(PurchaseStage.AWAITING_PAYMENT, Map.of("payment_attempts", 1))
                .moveTo(PurchaseStage.CONFIRMED, Map.of("last_four", "4242"));
        assertTrue(confirmed.is(PurchaseStatus.CONFIRMED));
        assertEquals(Map.of("status", "approved", "payment_attempts", 1, "last_four", "4242"), confirmed.payment());
        assertEquals(1, confirmed.withDetails(List.of(new PriceLine(PriceLine.Kind.TICKET, "general", "Boleta", 1, 1)), List.of())
                .lines().size());
    }

    @Test
    @DisplayName("Solo el personal valida boletas")
    void staff() {
        assertFalse(ANA.isStaff());
        assertTrue(new Buyer(1, "", "", "", "", "admin").isStaff());
        assertTrue(new Buyer(1, "", "", "", "", "scanner").isStaff());
    }

    @Test
    @DisplayName("Los datos se comparan por su valor, no por su identidad")
    void valueObjects() {
        final OffsetDateTime when = OffsetDateTime.parse("2026-12-04T10:00:00Z");
        assertEquals(new Ticket(1, 2, "CINE-1", "A1", TicketStatus.ACTIVE, when), new Ticket(1, 2, "CINE-1", "A1", TicketStatus.ACTIVE, when));
        assertEquals(new Refund("voided", "Anulada"), new Refund("voided", "Anulada"));
        assertEquals(new SeatQuery(5, 2, SHOW), new SeatQuery(5, 2, SHOW));
        assertEquals(new PurchaseFilter(7, 2, PurchaseStatus.PENDING, 0, 10), new PurchaseFilter(7, 2, PurchaseStatus.PENDING, 0, 10));
        assertEquals(new PeriodSales(when, 1, 2, 3), new PeriodSales(when, 1, 2, 3));
        assertEquals(new MovieSales(2, "", 1, 1, 10, 4, 6), new MovieSales(2, "", 1, 1, 10, 4, 6));
    }
}
