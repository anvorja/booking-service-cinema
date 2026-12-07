package co.cinemaplus.booking.usecase;

import static co.cinemaplus.booking.usecase.World.ANA;
import static co.cinemaplus.booking.usecase.World.DOORMAN;
import static co.cinemaplus.booking.usecase.World.TONIGHT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.cinemaplus.booking.model.exceptions.ConflictException;
import co.cinemaplus.booking.model.exceptions.DomainException;
import co.cinemaplus.booking.model.exceptions.NotAllowedException;
import co.cinemaplus.booking.model.exceptions.NotAuthenticatedException;
import co.cinemaplus.booking.model.exceptions.NotFoundException;
import co.cinemaplus.booking.model.exceptions.RejectedRequestException;
import co.cinemaplus.booking.model.exceptions.ServiceUnavailableException;
import co.cinemaplus.booking.model.purchase.Cart;
import co.cinemaplus.booking.model.purchase.Checkout;
import co.cinemaplus.booking.model.purchase.MovieChange;
import co.cinemaplus.booking.model.purchase.OrderContext;
import co.cinemaplus.booking.model.purchase.PaymentApproval;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.SeatQuery;
import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.model.purchase.Showtime;
import co.cinemaplus.booking.model.purchase.TicketStatus;
import co.cinemaplus.booking.model.sales.MovieSales;
import co.cinemaplus.booking.model.sales.Period;
import co.cinemaplus.booking.model.sales.PeriodSales;
import co.cinemaplus.booking.model.sales.SalesSummary;
import co.cinemaplus.booking.model.sales.gateways.SalesReports;
import co.cinemaplus.booking.usecase.findpurchases.FindPurchasesUseCase;
import co.cinemaplus.booking.usecase.findsales.FindSalesUseCase;
import co.cinemaplus.booking.usecase.syncdirectory.SyncDirectoryUseCase;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UseCasesTest {
    private static final Show NO_SHOW = new Show(null, null, null);
    private final World world = new World();

    private static Cart seats(String... seats) {
        return new Cart(2, seats.length, new Show(5, null, null), List.of(seats), Map.of());
    }

    private static Cart general(Show show) {
        return new Cart(2, 1, show, List.of(), Map.of());
    }

    private int buy() {
        return world.buy.buy(ANA, seats("A1"), null).id();
    }

    private int paid() {
        final int id = buy();
        world.requestPayment.onInventoryReserved(id);
        world.confirm.confirm(world.approval(id));
        return id;
    }

    private static void fails(String code, Runnable action) {
        assertEquals(code, assertThrows(DomainException.class, action::run).getCode());
    }

    private boolean announced(String event) {
        return world.log.stream().anyMatch(entry -> entry.startsWith(event));
    }

    // ── Comprar ──

    @Test
    @DisplayName("Comprar deja la compra pendiente, retiene la silla y pide el cupo")
    void buys() {
        final Purchase purchase = world.buy.buy(ANA, seats("A1"), null);
        assertEquals(PurchaseStatus.PENDING, purchase.status());
        assertEquals(20_000, purchase.total());
        assertEquals(Map.of("A1", purchase.id()), world.held);
        assertTrue(announced("order.created"));
    }

    @Test
    @DisplayName("Sin función se usa el cupo de la película; si llegan fecha y hora, se busca la función")
    void findsTheShowtime() {
        world.repeatedCodes = 1;
        assertEquals(null, world.buy.buy(ANA, general(NO_SHOW), null).show().id());
        assertEquals(null, world.buy.buy(ANA, general(new Show(null, TONIGHT.date(), null)), null).show().id());
        assertEquals(5, world.buy.buy(ANA, general(new Show(null, TONIGHT.date(), "19:00")), null).show().id());
        world.derivedShowtime = null;
        assertEquals(null, world.buy.buy(ANA, general(new Show(null, TONIGHT.date(), "19:00")), null).show().id());
    }

    @Test
    @DisplayName("No se vende sin cupo, sin función, sin Redis ni cuando ya empezó")
    void rejectsImpossiblePurchases() {
        fails(NotFoundException.CODE, () -> world.buy.buy(ANA, new Cart(99, 1, NO_SHOW, List.of(), Map.of()), null));
        world.showtime = new Showtime(TONIGHT, 0, null, null, null);
        fails(RejectedRequestException.CODE, this::buy);
        world.showtime = new Showtime(TONIGHT, 50, null, null, null);
        world.pass(Duration.ofHours(9));
        fails(RejectedRequestException.CODE, this::buy);
        world.showtime = null;
        fails(NotFoundException.CODE, this::buy);
        world.memoryUp = false;
        fails(ServiceUnavailableException.CODE, this::buy);
    }

    @Test
    @DisplayName("Una silla vendida, retenida, dañada o inexistente se rechaza y no deja otras retenidas")
    void rejectsTakenSeats() {
        world.held.put("A2", 999);
        fails(ConflictException.CODE, () -> world.buy.buy(ANA, seats("A1", "A2"), null));
        assertEquals(Map.of("A2", 999), world.held);
        fails(ConflictException.CODE, () -> world.buy.buy(ANA, seats("B9"), null));
        fails(RejectedRequestException.CODE, () -> world.buy.buy(ANA, seats("Z1"), null));
        world.held.clear();
        paid();
        fails(ConflictException.CODE, this::buy);
        world.room = null;
        final int two = world.buy.buy(ANA, seats("C1", "C2"), null).id();
        world.requestPayment.request(two);
        world.confirm.confirm(world.approval(two));
        fails(ConflictException.CODE, () -> world.buy.buy(ANA, seats("C1", "C2"), null));
    }

    @Test
    @DisplayName("Reintentar devuelve la misma compra; si ya se canceló, compra de nuevo")
    void retriesOnce() {
        final int first = world.buy.buy(ANA, seats("A1"), "intento-1").id();
        assertEquals(first, world.buy.buy(ANA, seats("A1"), "intento-1").id());
        world.cancel.cancel(first, "prueba");
        final int second = world.buy.buy(ANA, seats("A1"), "intento-1").id();
        assertNotEquals(first, second);
        world.purchases.computeIfPresent(second, (id, purchase) -> forced(purchase, PurchaseStatus.REFUNDED));
        world.held.clear();
        assertNotEquals(second, world.buy.buy(ANA, seats("A1"), "intento-1").id());
    }

    @Test
    @DisplayName("Si no se pudo guardar, no queda nada retenido")
    void undoesAFailedPurchase() {
        world.saveFailure = new IllegalStateException();
        assertThrows(IllegalStateException.class, this::buy);
        assertThrows(IllegalStateException.class, () -> world.buy.buy(ANA, general(NO_SHOW), null));
        assertTrue(world.held.isEmpty() && world.checkouts.isEmpty());
    }

    @Test
    @DisplayName("Si la conexión se corta después de guardar, la compra sigue su curso")
    void keepsASavedPurchase() {
        world.answerLost = true;
        final int id = buy();
        assertEquals(Map.of("A1", id), world.held);
        world.requestPayment.onInventoryReserved(id);
        assertTrue(announced("payment.initiated"));
    }

    @Test
    @DisplayName("La comida debe existir en el menú")
    void quotesFood() {
        assertEquals(3, world.quote.quote(new Cart(2, 1, NO_SHOW, List.of(), Map.of("f1", 1))).size());
        fails(RejectedRequestException.CODE, () -> world.quote.quote(new Cart(2, 1, NO_SHOW, List.of(), Map.of("nada", 1))));
        assertEquals(1, world.quote.menu().size());
        assertEquals(4_800, world.quote.prices().serviceFee());
    }

    // ── Pedir el cobro ──

    @Test
    @DisplayName("Con cupo se pide el cobro una vez, aunque el aviso llegue repetido")
    void requestsPayment() {
        final int id = buy();
        world.requestPayment.onInventoryReserved(id);
        world.requestPayment.onInventoryReserved(id);
        assertEquals(1, world.log.stream().filter(entry -> entry.startsWith("payment.initiated")).count());
        assertEquals("awaiting_payment_result", world.purchases.get(id).payment().get("status"));
    }

    @Test
    @DisplayName("Un cupo reservado para una compra cancelada se libera")
    void releasesALateReservation() {
        final int id = buy();
        world.cancel.cancelWithoutInventory(id, "sin cupo");
        assertFalse(announced("inventory.release"));
        world.requestPayment.onInventoryReserved(id);
        assertTrue(announced("inventory.release"));
        world.requestPayment.onInventoryReserved(99);
    }

    @Test
    @DisplayName("Sin el estado del cobro, la compra se cancela")
    void cancelsWithoutCheckout() {
        final int id = buy();
        world.checkouts.clear();
        world.requestPayment.request(id);
        assertEquals(PurchaseStatus.CANCELLED, world.status(id));
    }

    @Test
    @DisplayName("Si no se puede pedir el cobro, queda para reintentar; una compra cancelada no se cobra")
    void retriesPayment() {
        final int id = buy();
        world.saveFailure = new IllegalStateException();
        assertThrows(IllegalStateException.class, () -> world.requestPayment.request(id));
        assertEquals(Checkout.State.PAYMENT_RETRY, world.checkouts.get(id).state());
        world.saveFailure = null;
        world.pass(Duration.ofMinutes(1));
        world.purchases.computeIfPresent(id, (key, purchase) -> forced(purchase, PurchaseStatus.CANCELLED));
        world.requestPayment.request(id);
        assertFalse(announced("payment.initiated"));
    }

    // ── Confirmar ──

    @Test
    @DisplayName("Pagada se confirma una sola vez y suelta la retención")
    void confirms() {
        final int id = buy();
        final PaymentApproval approval = world.approval(id);
        world.confirm.confirm(approval);
        world.confirm.confirm(approval);
        assertEquals(PurchaseStatus.CONFIRMED, world.status(id));
        assertEquals(1, world.tickets.size());
        assertTrue(world.held.isEmpty() && world.checkouts.isEmpty());
        assertEquals(1, world.log.stream().filter(entry -> entry.startsWith("purchase.confirmed")).count());
    }

    @Test
    @DisplayName("Un pago sin función o de una compra desconocida no falla")
    void confirmsWithoutShowtime() {
        final int id = world.buy.buy(ANA, general(NO_SHOW), null).id();
        final PaymentApproval approval = world.approval(id);
        world.confirm.confirm(approval);
        assertEquals(PurchaseStatus.CONFIRMED, world.status(id));
        world.purchases.clear();
        world.confirm.confirm(approval);
        assertFalse(announced("refund"));
    }

    @Test
    @DisplayName("Un pago que llega tarde se devuelve; si payment no responde, se reintenta")
    void returnsALatePayment() {
        final int id = buy();
        final PaymentApproval approval = world.approval(id);
        world.cancel.cancel(id, "vencida");
        world.refund = null;
        world.confirm.confirm(approval);
        assertEquals(List.of(id), world.findOwedRefunds());
        world.refund = new co.cinemaplus.booking.model.purchase.Refund("voided", "");
        world.reconcile.reconcile();
        assertTrue(world.findOwedRefunds().isEmpty());
    }

    @Test
    @DisplayName("Si otra persona ya tiene la silla, se cancela y se devuelve el dinero")
    void returnsADoubleSale() {
        final int id = buy();
        final PaymentApproval approval = world.approval(id);
        world.seatTakenOnIssue = true;
        world.confirm.confirm(approval);
        assertEquals(PurchaseStatus.CANCELLED, world.status(id));
        world.seatTakenOnIssue = false;
        paid();
        world.room = null;
        final int late = world.buy.buy(ANA, general(TONIGHT), null).id();
        final OrderContext order = OrderContext.of(world.purchases.get(late), world.showtime, approval.order().tickets());
        world.confirm.confirm(new PaymentApproval(order, "tx", "ref", "CARD", "1"));
        assertEquals(PurchaseStatus.CANCELLED, world.status(late));
        assertTrue(announced("refund " + late));
    }

    // ── Cancelar una compra pagada ──

    @Test
    @DisplayName("Se reembolsa hasta media hora antes, y solo a su dueño")
    void refunds() {
        final int id = paid();
        fails(NotFoundException.CODE, () -> world.refundPurchase.refund(id, DOORMAN));
        assertEquals(PurchaseStatus.REFUNDED, world.refundPurchase.refund(id, ANA).status());
        assertTrue(announced("order.refunded"));
        fails(RejectedRequestException.CODE, () -> world.refundPurchase.refund(id, ANA));
        fails(NotFoundException.CODE, () -> world.refundPurchase.refund(99, ANA));
    }

    @Test
    @DisplayName("No se reembolsa una función próxima, pasada o con una boleta ya usada")
    void doesNotRefund() {
        final int id = paid();
        world.pass(Duration.ofMinutes(8 * 60 + 40));
        fails(RejectedRequestException.CODE, () -> world.refundPurchase.refund(id, ANA));
        world.pass(Duration.ofHours(1));
        fails(RejectedRequestException.CODE, () -> world.refundPurchase.refund(id, ANA));
        world.pass(Duration.ofHours(-9));
        world.tickets.values().stream().toList().forEach(ticket -> world.update(ticket, TicketStatus.USED));
        fails(RejectedRequestException.CODE, () -> world.refundPurchase.refund(id, ANA));
        world.busy = true;
        fails(ConflictException.CODE, () -> world.refundPurchase.refund(id, ANA));
    }

    // ── Reconciliar ──

    @Test
    @DisplayName("Sin respuesta de inventory se cancela, salvo que ya hubiera reservado")
    void reconcilesInventory() {
        final int id = buy();
        world.reconcile.reconcile();
        assertEquals(PurchaseStatus.PENDING, world.status(id));
        world.pass(Duration.ofMinutes(2));
        world.reserved = true;
        world.reconcile.reconcile();
        assertTrue(announced("payment.initiated"));

        final World other = new World();
        final int lost = other.buy.buy(ANA, seats("A1"), null).id();
        other.pass(Duration.ofMinutes(2));
        other.reconcile.reconcile();
        assertEquals(PurchaseStatus.CANCELLED, other.status(lost));
    }

    @Test
    @DisplayName("El cobro se vuelve a pedir hasta tres veces; después se espera a que venza")
    void reconcilesPayment() {
        final int id = buy();
        world.requestPayment.request(id);
        for (int round = 0; round < 5; round++) {
            world.reconcile.reconcile();
            world.pass(Duration.ofMinutes(1));
        }
        assertEquals(3, world.checkouts.get(id).attempts());
        world.pass(Duration.ofMinutes(25));
        world.reconcile.reconcile();
        assertEquals(PurchaseStatus.CANCELLED, world.status(id));
        assertTrue(announced("refund"));
    }

    @Test
    @DisplayName("Un cobro que no se pudo pedir se reintenta y, tras tres veces, se cancela")
    void reconcilesFailedRequests() {
        final int id = buy();
        final Checkout failed = world.checkouts.get(id).attempt(Checkout.State.PAYMENT_RETRY, World.TONIGHT.date().atStartOfDay()
                .atOffset(java.time.ZoneOffset.UTC), null);
        world.checkouts.put(id, failed);
        world.reconcile.reconcile();
        assertTrue(announced("payment.initiated"));
        world.checkouts.put(id, new Checkout(failed.order(), Checkout.State.PAYMENT_RETRY, failed.createdAt(), 3, null, null));
        world.reconcile.reconcile();
        assertEquals(PurchaseStatus.CANCELLED, world.status(id));
    }

    @Test
    @DisplayName("Sin estado del cobro se cancela, y sin vencimiento se cuenta desde la compra")
    void reconcilesLostState() {
        final int id = buy();
        world.checkouts.clear();
        world.reconcile.reconcile();
        assertEquals(PurchaseStatus.CANCELLED, world.status(id));
        final int other = world.buy.buy(ANA, seats("A2"), null).id(); // la A1 sigue retenida hasta que venza
        final Checkout checkout = world.checkouts.get(other);
        world.checkouts.put(other, new Checkout(checkout.order(), Checkout.State.AWAITING_PAYMENT_RESULT, checkout.createdAt(), 3, null,
                null));
        world.pass(Duration.ofMinutes(15));
        world.reconcile.reconcile();
        assertEquals(PurchaseStatus.CANCELLED, world.status(other));
    }

    // ── Entrada ──

    @Test
    @DisplayName("Una boleta entra una sola vez, y solo la valida el personal")
    void validatesTickets() {
        final int id = paid();
        final String code = world.tickets.keySet().iterator().next();
        fails(NotAllowedException.CODE, () -> world.validate.validate(code, ANA));
        fails(NotFoundException.CODE, () -> world.validate.validate("NADA", DOORMAN));
        assertEquals(TicketStatus.USED, world.validate.validate(code, DOORMAN).status());
        fails(ConflictException.CODE, () -> world.validate.validate(code, DOORMAN));
        world.update(world.tickets.get(code), TicketStatus.CANCELLED);
        fails(ConflictException.CODE, () -> world.validate.validate(code, DOORMAN));
        world.update(world.tickets.get(code), TicketStatus.ACTIVE);
        world.seatUsed = true;
        fails(ConflictException.CODE, () -> world.validate.validate(code, DOORMAN));
        assertEquals(TicketStatus.CANCELLED, world.tickets.get(code).status());
        world.update(world.tickets.get(code), TicketStatus.ACTIVE);
        world.purchases.computeIfPresent(id, (key, purchase) -> forced(purchase, PurchaseStatus.REFUNDED));
        fails(ConflictException.CODE, () -> world.validate.validate(code, DOORMAN));
    }

    // ── Consultas y copias locales ──

    @Test
    @DisplayName("Cada quien ve solo sus compras")
    void findsPurchases() {
        final FindPurchasesUseCase find = new FindPurchasesUseCase(world, world, world);
        final int id = paid();
        assertEquals(id, find.one(id, ANA).id());
        fails(NotFoundException.CODE, () -> find.one(id, DOORMAN));
        assertEquals(ANA, find.buyer(ANA.email()));
        fails(NotAuthenticatedException.CODE, () -> find.buyer("nadie@example.com"));
        assertTrue(find.anyBuyer("nadie@example.com").isEmpty() && find.hasSeen(ANA, 2));
        assertEquals(1, find.search(null).size());
        assertEquals(List.of("A1"), find.occupiedSeats(new SeatQuery(5, null, NO_SHOW)));
    }

    @Test
    @DisplayName("Las copias de personas y películas siguen a sus dueños")
    void syncsDirectory() {
        final SyncDirectoryUseCase sync = new SyncDirectoryUseCase(world);
        final MovieChange change = new MovieChange(2, null, null, null, null, null, null, null, null, false);
        sync.register(ANA);
        sync.setBuyerActive(7, false);
        sync.addMovie(change);
        sync.updateMovie(change);
        assertEquals(List.of("buyer 7", "buyer 7 false", "movie+ 2", "movie 2"), world.log);
    }

    @Test
    @DisplayName("Los reportes salen de las ventas")
    void findsSales() {
        final FindSalesUseCase sales = new FindSalesUseCase(new SalesReports() {
            @Override
            public SalesSummary summary() {
                return new SalesSummary(1, 2, 3, 4, 5, 6, 7, "COP");
            }

            @Override
            public List<MovieSales> byMovie() {
                return List.of(new MovieSales(2, "Los Domingos", 1, 1, 10, 4, 6));
            }

            @Override
            public List<PeriodSales> byPeriod(Period period) {
                return List.of(new PeriodSales(null, period.ordinal(), 1, 1));
            }
        });
        assertEquals("COP", sales.summary().currency());
        assertEquals(6, sales.byMovie().getFirst().netRevenue());
        assertEquals(1, sales.byPeriod(Period.WEEKLY).getFirst().purchasesCount());
    }

    /** Lo deja en ese estado como si otro proceso lo hubiera hecho, sin pasar por las reglas de la saga. */
    private static Purchase forced(Purchase purchase, PurchaseStatus status) {
        return new Purchase(purchase.id(), purchase.buyer(), purchase.movie(), purchase.show(), purchase.quantity(),
                purchase.total(), status, purchase.payment(), purchase.lines(), purchase.tickets(), purchase.createdAt());
    }
}
