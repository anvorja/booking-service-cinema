package co.cinemaplus.booking.usecase.buytickets;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Cart;
import co.cinemaplus.booking.model.purchase.Checkout;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.OrderContext;
import co.cinemaplus.booking.model.purchase.PriceLine;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.model.purchase.Showtime;
import co.cinemaplus.booking.model.purchase.TicketSlip;
import co.cinemaplus.booking.model.purchase.gateways.BookingEvents;
import co.cinemaplus.booking.model.purchase.gateways.Catalog;
import co.cinemaplus.booking.model.purchase.gateways.CheckoutStore;
import co.cinemaplus.booking.model.purchase.gateways.Locks;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import co.cinemaplus.booking.model.purchase.gateways.SeatHolds;
import co.cinemaplus.booking.model.purchase.gateways.TicketRepository;
import co.cinemaplus.booking.model.purchase.gateways.UnitOfWork;
import co.cinemaplus.booking.usecase.holdseats.HoldSeatsUseCase;
import co.cinemaplus.booking.usecase.quotepurchase.QuotePurchaseUseCase;

/**
 * Crea la compra sin pagar y pide el cupo. Lo demás avanza por eventos.
 * Las consultas a otros servicios van fuera de la transacción: no ocupan conexiones mientras responden.
 */
public class BuyTicketsUseCase {
    /** Cuánto espera un reintento a que termine el primer intento. */
    private static final Duration PATIENCE = Duration.ofSeconds(30);
    private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final int CODE_LENGTH = 7;

    private final SecureRandom random = new SecureRandom();
    private final PurchaseRepository purchases;
    private final TicketRepository tickets;
    private final QuotePurchaseUseCase quotePurchase;
    private final HoldSeatsUseCase holdSeats;
    private final Catalog catalog;
    private final SeatHolds holds;
    private final CheckoutStore checkouts;
    private final BookingEvents events;
    private final UnitOfWork unitOfWork;
    private final Locks locks;
    private final Clock clock;

    public BuyTicketsUseCase(PurchaseRepository purchases, TicketRepository tickets, QuotePurchaseUseCase quotePurchase,
                             HoldSeatsUseCase holdSeats, Catalog catalog, SeatHolds holds, CheckoutStore checkouts,
                             BookingEvents events, UnitOfWork unitOfWork, Locks locks, Clock clock) {
        this.purchases = purchases;
        this.tickets = tickets;
        this.quotePurchase = quotePurchase;
        this.holdSeats = holdSeats;
        this.catalog = catalog;
        this.holds = holds;
        this.checkouts = checkouts;
        this.events = events;
        this.unitOfWork = unitOfWork;
        this.locks = locks;
        this.clock = clock;
    }

    /** attempt: si se repite, devuelve la misma compra. Nulo si el cliente no lo envía. */
    public Purchase buy(Buyer buyer, Cart cart, String attempt) {
        if (attempt == null) {
            return create(buyer, cart, null);
        }
        return locks.exclusively("buy:%d:%s".formatted(buyer.id(), attempt), PATIENCE,
                () -> findPrevious(buyer, attempt).orElseGet(() -> create(buyer, cart, attempt)));
    }

    private Optional<Purchase> findPrevious(Buyer buyer, String attempt) {
        final Optional<Purchase> previous = purchases.findByAttempt(buyer.id(), attempt);
        previous.filter(BuyTicketsUseCase::isOver).ifPresent(purchase -> purchases.forgetAttempt(purchase.id()));
        return previous.filter(purchase -> !isOver(purchase));
    }

    /** Ya no sirve: se compra de nuevo. */
    private static boolean isOver(Purchase purchase) {
        return purchase.is(PurchaseStatus.CANCELLED) || purchase.is(PurchaseStatus.REFUNDED);
    }

    private Purchase create(Buyer buyer, Cart cart, String attempt) {
        if (!holds.isAvailable()) {
            throw new BookingException(Reason.UNAVAILABLE,
                    "No podemos procesar compras en este momento. Intenta de nuevo en unos minutos.");
        }
        final Movie movie = quotePurchase.movie(cart.movieId());
        final Showtime showtime = findShowtime(cart);
        final Show show = showtime == null ? cart.show() : showtime.show();
        checkAvailability(cart, showtime == null ? movie.availableTickets() : showtime.availableTickets());
        if (show.startsBefore(OffsetDateTime.now(clock))) {
            throw new BookingException(Reason.REJECTED, "Esta función ya empezó. Elige otra.");
        }
        final List<PriceLine> lines = quotePurchase.quote(movie, cart);
        final double total = lines.stream().mapToInt(PriceLine::total).sum();
        final Purchase purchase = new Purchase(purchases.nextId(), buyer, movie, show, cart.quantity(), total,
                PurchaseStatus.PENDING, Map.of("payment_method", "wompi", "status", "pending_inventory"), lines, List.of(),
                OffsetDateTime.now(clock));
        return save(purchase, cart, showtime, attempt);
    }

    private Showtime findShowtime(Cart cart) {
        final Show show = cart.show();
        Integer id = show.id();
        if (id == null && show.date() != null && show.time() != null) {
            id = catalog.findShowtimeId(cart.movieId(), show.date(), show.time()).orElse(null);
        }
        return id == null ? null : catalog.findShowtime(cart.movieId(), id).orElseThrow(
                () -> new BookingException(Reason.NOT_FOUND, "La función seleccionada no existe o no está disponible."));
    }

    private static void checkAvailability(Cart cart, int available) {
        if (available < cart.quantity()) {
            throw new BookingException(Reason.REJECTED, "Solo quedan %d boletos disponibles.".formatted(available));
        }
    }

    private Purchase save(Purchase purchase, Cart cart, Showtime showtime, String attempt) {
        final boolean holdsSeats = showtime != null && !cart.seats().isEmpty();
        if (holdsSeats) {
            holdSeats.hold(cart, showtime.show().id(), purchase.id());
        }
        try {
            checkouts.save(Checkout.start(OrderContext.of(purchase, showtime, slips(cart)), purchase.createdAt()));
            return unitOfWork.execute(() -> {
                purchases.add(purchase, attempt);
                events.orderCreated(purchase);
                return purchase;
            });
        } catch (RuntimeException e) {
            // Si la conexión se cortó al guardar, pudo quedar guardada. Sin poder comprobarlo no se suelta nada: vence solo.
            if (purchases.find(purchase.id()).isPresent()) {
                return purchase;
            }
            if (holdsSeats) {
                holds.release(showtime.show().id(), cart.seats(), purchase.id());
            }
            checkouts.delete(purchase.id());
            throw e;
        }
    }

    private List<TicketSlip> slips(Cart cart) {
        return IntStream.range(0, cart.quantity()).mapToObj(index -> cart.seats().isEmpty()
                ? TicketSlip.withoutSeat(newCode(), index + 1) : TicketSlip.of(newCode(), cart.seats().get(index))).toList();
    }

    private String newCode() {
        String code;
        do {
            code = "CINE-" + random.ints(CODE_LENGTH, 0, LETTERS.length()).mapToObj(LETTERS::charAt)
                    .map(String::valueOf).collect(Collectors.joining());
        } while (!tickets.isCodeFree(code));
        return code;
    }
}
