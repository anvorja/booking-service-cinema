package co.cinemaplus.booking.api;

import co.cinemaplus.booking.api.PurchaseResponses.PricingView;
import co.cinemaplus.booking.api.PurchaseResponses.PurchaseRow;
import co.cinemaplus.booking.api.PurchaseResponses.PurchaseView;
import co.cinemaplus.booking.api.PurchaseResponses.QuoteView;
import co.cinemaplus.booking.api.PurchaseResponses.TicketView;
import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.PurchaseFilter;
import co.cinemaplus.booking.model.purchase.SeatQuery;
import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.usecase.buytickets.BuyTicketsUseCase;
import co.cinemaplus.booking.usecase.findpurchases.FindPurchasesUseCase;
import co.cinemaplus.booking.usecase.quotepurchase.QuotePurchaseUseCase;
import co.cinemaplus.booking.usecase.refundpurchase.RefundPurchaseUseCase;
import co.cinemaplus.booking.usecase.validateticket.ValidateTicketUseCase;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/purchases")
public class PurchaseController {
    private static final int MIN_KEY = 8;
    private static final int MAX_KEY = 64;
    private static final int MAX_PAGE = 50;

    private final BuyTicketsUseCase buyTickets;
    private final QuotePurchaseUseCase quotePurchase;
    private final FindPurchasesUseCase findPurchases;
    private final RefundPurchaseUseCase refundPurchase;
    private final ValidateTicketUseCase validateTicket;

    public PurchaseController(BuyTicketsUseCase buyTickets, QuotePurchaseUseCase quotePurchase, FindPurchasesUseCase findPurchases,
                              RefundPurchaseUseCase refundPurchase, ValidateTicketUseCase validateTicket) {
        this.buyTickets = buyTickets;
        this.quotePurchase = quotePurchase;
        this.findPurchases = findPurchases;
        this.refundPurchase = refundPurchase;
        this.validateTicket = validateTicket;
    }

    /** Repetir la petición con el mismo Idempotency-Key devuelve la misma compra. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PurchaseView buy(@RequestBody PurchaseBody body, Authentication user,
                            @RequestHeader(name = "Idempotency-Key", required = false) String attempt) {
        if (attempt != null && (attempt.length() < MIN_KEY || attempt.length() > MAX_KEY)) {
            throw new BookingException(Reason.MALFORMED, "Idempotency-Key debe tener entre 8 y 64 caracteres.");
        }
        return PurchaseView.of(buyTickets.buy(findPurchases.buyer(user.getName()), body.toCart(), attempt));
    }

    @GetMapping
    public List<PurchaseRow> mine(Authentication user, @RequestParam(name = "skip", defaultValue = "0") int skip,
                                  @RequestParam(name = "limit", defaultValue = "10") int limit) {
        final Buyer buyer = findPurchases.buyer(user.getName());
        return findPurchases.search(new PurchaseFilter(buyer.id(), null, null, Math.max(skip, 0), Math.clamp(limit, 1, MAX_PAGE)))
                .stream().map(PurchaseRow::of).toList();
    }

    @GetMapping("/{id}")
    public PurchaseView one(@PathVariable("id") int id, Authentication user) {
        return PurchaseView.of(findPurchases.one(id, findPurchases.buyer(user.getName())));
    }

    @PostMapping("/{id}/cancel")
    public PurchaseView cancel(@PathVariable("id") int id, Authentication user) {
        return PurchaseView.of(refundPurchase.refund(id, findPurchases.buyer(user.getName())));
    }

    @PostMapping("/tickets/{code}/validate")
    public TicketView validate(@PathVariable("code") String code, Authentication user) {
        return TicketView.of(validateTicket.validate(code, findPurchases.buyer(user.getName())));
    }

    @GetMapping("/pricing")
    public PricingView pricing(@RequestParam("movie_id") int movieId) {
        return PricingView.of(quotePurchase.movie(movieId), quotePurchase.prices(), quotePurchase.menu());
    }

    @PostMapping("/quote")
    public QuoteView quote(@RequestBody PurchaseBody body) {
        return QuoteView.of(quotePurchase.quote(body.toCart()));
    }

    @GetMapping("/showtimes/{showtimeId}/occupied-seats")
    public SeatsView occupiedSeats(@PathVariable("showtimeId") int showtimeId,
                                   @RequestParam(name = "movie_id", required = false) Integer movieId,
                                   @RequestParam(name = "show_date", required = false) LocalDate date,
                                   @RequestParam(name = "show_time", required = false) String time) {
        return new SeatsView(showtimeId, findPurchases.occupiedSeats(new SeatQuery(showtimeId, movieId, new Show(null, date, time))));
    }

    public record SeatsView(int showtimeId, List<String> seats) { }
}
