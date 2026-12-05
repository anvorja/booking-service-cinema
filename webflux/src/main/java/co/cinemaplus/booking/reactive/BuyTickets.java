package co.cinemaplus.booking.reactive;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Cart;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.OrderContext;
import co.cinemaplus.booking.model.purchase.PriceLine;
import co.cinemaplus.booking.model.purchase.PricePolicy;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.Showtime;
import co.cinemaplus.booking.model.purchase.TicketSlip;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Los mismos pasos, en el mismo orden, que BuyTicketsUseCase. */
@Component
public class BuyTickets {
    private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final int CODE_LENGTH = 7;
    private static final PricePolicy PRICES = new PricePolicy(5_700, Set.of("K", "L", "M", "N", "O", "P"), 4_800);

    private final SecureRandom random = new SecureRandom();
    private final BookingStore store;
    private final SeatMemory memory;
    private final ReactiveCatalog catalog;

    public BuyTickets(BookingStore store, SeatMemory memory, ReactiveCatalog catalog) {
        this.store = store;
        this.memory = memory;
        this.catalog = catalog;
    }

    public Mono<Purchase> buy(Buyer buyer, Cart cart) {
        return memory.ping()
                .then(store.findMovie(cart.movieId()).switchIfEmpty(missing("Película no disponible")))
                .flatMap(movie -> catalog.findShowtime(cart.movieId(), cart.show().id())
                        .switchIfEmpty(missing("La función no existe."))
                        .flatMap(showtime -> create(buyer, cart, movie, showtime)));
    }

    private Mono<Purchase> create(Buyer buyer, Cart cart, Movie movie, Showtime showtime) {
        if (showtime.availableTickets() < cart.quantity() || showtime.show().startsBefore(OffsetDateTime.now(ZoneOffset.UTC))) {
            return Mono.error(() -> new BookingException(Reason.REJECTED, "La función no está disponible."));
        }
        final List<PriceLine> lines = PRICES.quote(movie, cart, Map.of());
        return store.nextId().flatMap(id -> save(new Purchase(id, buyer, movie, showtime.show(), cart.quantity(),
                lines.stream().mapToInt(PriceLine::total).sum(), PurchaseStatus.PENDING,
                Map.of("payment_method", "wompi", "status", "pending_inventory"), lines, List.of(),
                OffsetDateTime.now(ZoneOffset.UTC)), cart, showtime));
    }

    private Mono<Purchase> save(Purchase purchase, Cart cart, Showtime showtime) {
        return holdSeats(purchase, cart).then(slips(cart))
                .flatMap(slips -> memory.saveCheckout(OrderContext.of(purchase, showtime, slips), purchase.createdAt()))
                .then(store.add(purchase))
                .onErrorResume(error -> memory.release(purchase.show().id(), cart.seats(), purchase.id()).then(Mono.error(error)));
    }

    private Mono<Void> holdSeats(Purchase purchase, Cart cart) {
        final int showtimeId = purchase.show().id();
        return store.findSold(showtimeId, cart.seats()).collectList().filter(List::isEmpty).switchIfEmpty(taken())
                .then(catalog.findSeats(cart.movieId(), showtimeId).defaultIfEmpty(Map.of()))
                .filter(map -> map.isEmpty() || cart.seats().stream().allMatch(seat -> "available".equals(map.get(seat))))
                .switchIfEmpty(taken())
                .thenMany(Flux.fromIterable(cart.seats()))
                .concatMap(seat -> memory.hold(showtimeId, seat, purchase.id()).filter(Boolean::booleanValue).switchIfEmpty(taken()))
                .then();
    }

    private Mono<List<TicketSlip>> slips(Cart cart) {
        return Flux.fromIterable(cart.seats()).concatMap(seat -> newCode().map(code -> TicketSlip.of(code, seat))).collectList();
    }

    private Mono<String> newCode() {
        return Mono.fromSupplier(() -> "CINE-" + random.ints(CODE_LENGTH, 0, LETTERS.length()).mapToObj(LETTERS::charAt)
                .map(String::valueOf).collect(Collectors.joining())).filterWhen(store::isCodeFree).repeatWhenEmpty(tries -> tries);
    }

    private static <T> Mono<T> missing(String message) {
        return Mono.error(() -> new BookingException(Reason.NOT_FOUND, message));
    }

    private static <T> Mono<T> taken() {
        return Mono.error(() -> new BookingException(Reason.CONFLICT, "La silla no está disponible."));
    }
}
