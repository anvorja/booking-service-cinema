package co.cinemaplus.booking.api;

import co.cinemaplus.booking.api.PurchaseResponses.PurchaseView;
import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.reactive.BuyTickets;
import co.cinemaplus.booking.reactive.BookingStore;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
public class ReactivePurchaseController {
    private final BuyTickets buyTickets;
    private final BookingStore store;

    public ReactivePurchaseController(BuyTickets buyTickets, BookingStore store) {
        this.buyTickets = buyTickets;
        this.store = store;
    }

    @PostMapping("/api/v1/purchases")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<PurchaseView> buy(@RequestBody PurchaseBody body, Authentication user) {
        return store.findBuyer(user.getName()).flatMap(buyer -> buyTickets.buy(buyer, body.toCart())).map(PurchaseView::of);
    }

    @GetMapping("/health")
    public Mono<Map<String, String>> health() {
        return Mono.just(Map.of("status", "healthy", "runtime", "webflux"));
    }

    @ExceptionHandler
    public ResponseEntity<Map<String, String>> onDomainError(BookingException error) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("detail", error.getMessage()));
    }
}
