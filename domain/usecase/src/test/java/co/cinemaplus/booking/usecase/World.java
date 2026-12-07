package co.cinemaplus.booking.usecase;

import co.cinemaplus.booking.model.exceptions.OperationInProgressException;
import co.cinemaplus.booking.model.exceptions.SeatTakenException;
import co.cinemaplus.booking.model.exceptions.ServiceUnavailableException;
import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Checkout;
import co.cinemaplus.booking.model.purchase.CheckoutPolicy;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.MovieChange;
import co.cinemaplus.booking.model.purchase.OrderContext;
import co.cinemaplus.booking.model.purchase.PaymentApproval;
import co.cinemaplus.booking.model.purchase.PricePolicy;
import co.cinemaplus.booking.model.purchase.Product;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseFilter;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.Refund;
import co.cinemaplus.booking.model.purchase.SeatQuery;
import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.model.purchase.Showtime;
import co.cinemaplus.booking.model.purchase.Ticket;
import co.cinemaplus.booking.model.purchase.TicketSlip;
import co.cinemaplus.booking.model.purchase.TicketStatus;
import co.cinemaplus.booking.model.purchase.gateways.BookingEvents;
import co.cinemaplus.booking.model.purchase.gateways.Catalog;
import co.cinemaplus.booking.model.purchase.gateways.CheckoutStore;
import co.cinemaplus.booking.model.purchase.gateways.Directory;
import co.cinemaplus.booking.model.purchase.gateways.Locks;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import co.cinemaplus.booking.model.purchase.gateways.Refunds;
import co.cinemaplus.booking.model.purchase.gateways.SeatHolds;
import co.cinemaplus.booking.model.purchase.gateways.TicketRepository;
import co.cinemaplus.booking.model.purchase.gateways.UnitOfWork;
import co.cinemaplus.booking.usecase.buytickets.BuyTicketsUseCase;
import co.cinemaplus.booking.usecase.cancelpurchase.CancelPurchaseUseCase;
import co.cinemaplus.booking.usecase.confirmpurchase.ConfirmPurchaseUseCase;
import co.cinemaplus.booking.usecase.holdseats.HoldSeatsUseCase;
import co.cinemaplus.booking.usecase.quotepurchase.QuotePurchaseUseCase;
import co.cinemaplus.booking.usecase.reconcilepurchases.ReconcilePurchasesUseCase;
import co.cinemaplus.booking.usecase.refundpurchase.RefundPurchaseUseCase;
import co.cinemaplus.booking.usecase.requestpayment.RequestPaymentUseCase;
import co.cinemaplus.booking.usecase.returnmoney.ReturnMoneyUseCase;
import co.cinemaplus.booking.usecase.validateticket.ValidateTicketUseCase;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/** booking completo con los adaptadores en memoria. */
class World extends Clock implements PurchaseRepository, TicketRepository, Directory, Catalog, SeatHolds, Refunds, Locks,
        UnitOfWork, BookingEvents {
    static final Buyer ANA = new Buyer(7, "ana@example.com", "Ana", "Ruiz", "300", "customer");
    static final Buyer DOORMAN = new Buyer(9, "portero@example.com", "Luis", "Paz", "300", "scanner");
    static final Show TONIGHT = new Show(5, LocalDate.of(2026, 12, 4), "19:00");

    Instant now = Instant.parse("2026-12-04T15:00:00Z");
    final Map<Integer, Purchase> purchases = new LinkedHashMap<>();
    final Map<String, Integer> attempts = new HashMap<>();
    final Map<String, Ticket> tickets = new LinkedHashMap<>();
    final Map<Integer, Checkout> checkouts = new HashMap<>();
    final Map<String, Integer> held = new HashMap<>();
    final List<String> log = new ArrayList<>();
    final Map<String, Product> products = new HashMap<>(Map.of("f1", new Product("f1", "Confitería", "Combo", "", 10_000)));
    Map<String, String> room = Map.of("A1", "available", "A2", "available", "B9", "broken");
    Movie movie = new Movie(2, "Los Domingos", "Familia", 150, "PG", 20_000, 50, null);
    Showtime showtime = new Showtime(TONIGHT, 50, "Chipichape", "Cali", "2d");
    Integer derivedShowtime = 5;
    Refund refund = new Refund("voided", "Anulada");
    boolean memoryUp = true;
    boolean reserved;
    boolean seatUsed;
    boolean busy;
    boolean seatTakenOnIssue;
    boolean answerLost;
    RuntimeException saveFailure;
    int repeatedCodes;

    final CheckoutStore store = new CheckoutStore() {
        @Override
        public void save(Checkout checkout) {
            checkouts.put(checkout.order().orderId(), checkout);
        }

        @Override
        public Optional<Checkout> find(int orderId) {
            return Optional.ofNullable(checkouts.get(orderId));
        }

        @Override
        public void delete(int orderId) {
            checkouts.remove(orderId);
        }

        @Override
        public boolean isInventoryReserved(int orderId) {
            return reserved;
        }
    };
    final CheckoutPolicy policy = new CheckoutPolicy(Duration.ofMinutes(1), 3, Duration.ofMinutes(2), Duration.ofMinutes(10),
            Duration.ofMinutes(15));
    final QuotePurchaseUseCase quote = new QuotePurchaseUseCase(this, new PricePolicy(5_700, Set.of("K"), 4_800));
    final BuyTicketsUseCase buy = new BuyTicketsUseCase(this, this, quote, new HoldSeatsUseCase(this, this, this), this, this, store,
            this, this, this, this);
    final CancelPurchaseUseCase cancel = new CancelPurchaseUseCase(this, store, this, this, this);
    final RequestPaymentUseCase requestPayment = new RequestPaymentUseCase(this, store, cancel, this, this, policy, this);
    final ReturnMoneyUseCase returnMoney = new ReturnMoneyUseCase(this, this, this);
    final ConfirmPurchaseUseCase confirm = new ConfirmPurchaseUseCase(this, this, this, store, this, this, this, cancel, returnMoney);
    final RefundPurchaseUseCase refundPurchase = new RefundPurchaseUseCase(this, this, this, this, this, this, this, this);
    final ReconcilePurchasesUseCase reconcile = new ReconcilePurchasesUseCase(this, store, requestPayment, cancel, returnMoney, this,
            policy, this);
    final ValidateTicketUseCase validate = new ValidateTicketUseCase(this, this, this, this, this);

    void pass(Duration time) {
        now = now.plus(time);
    }

    PurchaseStatus status(int id) {
        return purchases.get(id).status();
    }

    PaymentApproval approval(int id) {
        return new PaymentApproval(checkouts.get(id).order(), "tx-1", "ref-1", "CARD", "4242");
    }

    @Override
    public int nextId() {
        return purchases.size() + 1;
    }

    @Override
    public void add(Purchase purchase, String attempt) {
        if (saveFailure != null) {
            throw saveFailure;
        }
        purchases.put(purchase.id(), purchase);
        if (attempt != null) {
            attempts.put(attempt, purchase.id());
        }
        if (answerLost) {
            throw new IllegalStateException();
        }
    }

    @Override
    public void update(Purchase purchase) {
        if (saveFailure != null) {
            throw saveFailure;
        }
        purchases.put(purchase.id(), purchase);
    }

    @Override
    public Optional<Purchase> find(int id) {
        return lock(id).map(found -> found.withDetails(found.lines(),
                tickets.values().stream().filter(ticket -> ticket.purchaseId() == id).toList()));
    }

    @Override
    public Optional<Purchase> lock(int id) {
        return Optional.ofNullable(purchases.get(id));
    }

    @Override
    public Optional<Purchase> findByAttempt(int buyerId, String attempt) {
        return Optional.ofNullable(attempts.get(attempt)).map(purchases::get);
    }

    @Override
    public void forgetAttempt(int id) {
        attempts.values().remove(id);
    }

    @Override
    public List<Purchase> search(PurchaseFilter filter) {
        return List.copyOf(purchases.values());
    }

    @Override
    public List<Purchase> findPending() {
        return purchases.values().stream().filter(purchase -> purchase.is(PurchaseStatus.PENDING)).toList();
    }

    @Override
    public List<Integer> findOwedRefunds() {
        return purchases.values().stream().filter(purchase -> purchase.payment().get("refund_pending") != null)
                .map(Purchase::id).toList();
    }

    @Override
    public boolean isCodeFree(String code) {
        return repeatedCodes-- <= 0;
    }

    @Override
    public void issue(Purchase purchase, List<TicketSlip> slips) {
        if (seatTakenOnIssue) {
            throw new SeatTakenException();
        }
        slips.forEach(slip -> tickets.put(slip.code(), new Ticket(tickets.size() + 1, purchase.id(), slip.code(), slip.seat(),
                TicketStatus.ACTIVE, OffsetDateTime.now(this))));
    }

    @Override
    public List<String> findSold(Purchase purchase, Collection<String> seats) {
        return findSold(0, seats);
    }

    @Override
    public List<String> findSold(int showtimeId, Collection<String> seats) {
        return tickets.values().stream().map(Ticket::seat).filter(seats::contains).toList();
    }

    @Override
    public List<String> findOccupied(SeatQuery query) {
        return tickets.values().stream().map(Ticket::seat).toList();
    }

    @Override
    public Optional<Ticket> find(String code) {
        return Optional.ofNullable(tickets.get(code));
    }

    @Override
    public void update(Ticket ticket, TicketStatus status) {
        tickets.put(ticket.code(), new Ticket(ticket.id(), ticket.purchaseId(), ticket.code(), ticket.seat(), status,
                ticket.createdAt()));
    }

    @Override
    public void cancelAll(int purchaseId) {
        List.copyOf(tickets.values()).forEach(ticket -> update(ticket, TicketStatus.CANCELLED));
    }

    @Override
    public boolean isSeatUsed(Ticket ticket) {
        return seatUsed;
    }

    @Override
    public boolean hasUsedTicket(int buyerId, int movieId) {
        return true;
    }

    @Override
    public Optional<Buyer> findBuyer(String email) {
        return findAnyBuyer(email);
    }

    @Override
    public Optional<Buyer> findAnyBuyer(String email) {
        return Optional.of(ANA).filter(buyer -> buyer.email().equals(email));
    }

    @Override
    public void saveBuyer(Buyer buyer) {
        log.add("buyer " + buyer.id());
    }

    @Override
    public void setBuyerActive(int id, boolean active) {
        log.add("buyer %d %s".formatted(id, active));
    }

    @Override
    public Optional<Movie> findMovie(int id) {
        return Optional.ofNullable(movie).filter(found -> found.id() == id);
    }

    @Override
    public void addMovie(MovieChange change) {
        log.add("movie+ " + change.id());
    }

    @Override
    public void updateMovie(MovieChange change) {
        log.add("movie " + change.id());
    }

    @Override
    public void changeAvailability(int movieId, int quantity) {
        log.add("availability " + quantity);
    }

    @Override
    public List<Product> menu() {
        return List.copyOf(products.values());
    }

    @Override
    public List<Product> findProducts(Collection<String> codes) {
        return products.values().stream().filter(product -> codes.contains(product.code())).toList();
    }

    @Override
    public Optional<Showtime> findShowtime(int movieId, int showtimeId) {
        return Optional.ofNullable(showtime);
    }

    @Override
    public Optional<Integer> findShowtimeId(int movieId, LocalDate date, String time) {
        return Optional.ofNullable(derivedShowtime);
    }

    @Override
    public Optional<Map<String, String>> findSeats(int movieId, int showtimeId) {
        return Optional.ofNullable(room);
    }

    @Override
    public boolean isAvailable() {
        return memoryUp;
    }

    @Override
    public boolean hold(int showtimeId, String seat, int orderId) {
        return held.putIfAbsent(seat, orderId) == null;
    }

    @Override
    public void release(int showtimeId, Collection<String> seats, int orderId) {
        seats.forEach(seat -> held.remove(seat, orderId));
    }

    @Override
    public Refund request(int orderId) {
        if (refund == null) {
            throw new ServiceUnavailableException("");
        }
        log.add("refund " + orderId);
        return refund;
    }

    @Override
    public <T> T exclusively(String name, Duration patience, Supplier<T> action) {
        if (busy) {
            throw new OperationInProgressException();
        }
        return action.get();
    }

    @Override
    public <T> T execute(Supplier<T> action) {
        return action.get();
    }

    @Override
    public void orderCreated(Purchase purchase) {
        log.add("order.created " + purchase.id());
    }

    @Override
    public void paymentRequested(OrderContext order, OffsetDateTime expiresAt) {
        log.add("payment.initiated " + expiresAt);
    }

    @Override
    public void inventoryReleased(Purchase purchase) {
        log.add("inventory.release " + purchase.quantity());
    }

    @Override
    public void confirmed(PaymentApproval approval) {
        log.add("purchase.confirmed " + approval.order().orderId());
    }

    @Override
    public void refunded(Purchase purchase, OffsetDateTime when) {
        log.add("order.refunded " + purchase.id());
    }

    @Override
    public void ticketValidated(Ticket ticket, Buyer staff, OffsetDateTime when) {
        log.add("ticket.validated " + ticket.code());
    }

    @Override
    public void discarded(String topic, String message, String error) {
        log.add("discarded " + topic);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return now;
    }
}
