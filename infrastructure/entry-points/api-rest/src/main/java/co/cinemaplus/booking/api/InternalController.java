package co.cinemaplus.booking.api;

import co.cinemaplus.booking.api.PurchaseResponses.AdminPurchaseView;
import co.cinemaplus.booking.api.PurchaseResponses.MovieSalesView;
import co.cinemaplus.booking.api.PurchaseResponses.SalesView;
import co.cinemaplus.booking.api.PurchaseResponses.UserPurchaseView;
import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseFilter;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.sales.Period;
import co.cinemaplus.booking.model.sales.SalesSummary;
import co.cinemaplus.booking.usecase.findpurchases.FindPurchasesUseCase;
import co.cinemaplus.booking.usecase.findsales.FindSalesUseCase;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Rutas para otros servicios y para la plataforma. */
@RestController
public class InternalController {
    private static final String INTERNAL = "/api/v1/purchases/internal";
    private static final int MAX_PAGE = 100;

    private final FindPurchasesUseCase findPurchases;
    private final FindSalesUseCase findSales;

    public InternalController(FindPurchasesUseCase findPurchases, FindSalesUseCase findSales) {
        this.findPurchases = findPurchases;
        this.findSales = findSales;
    }

    /** catalog-service: solo opina quien ya vio la película. */
    @GetMapping(INTERNAL + "/movies/{movieId}/used-ticket")
    public Viewer usedTicket(@PathVariable("movieId") int movieId, @RequestParam("user_email") String email) {
        return findPurchases.anyBuyer(email).map(buyer -> new Viewer(findPurchases.hasSeen(buyer, movieId), buyer.firstName()))
                .orElse(new Viewer(false, null));
    }

    @GetMapping(INTERNAL + "/users/{userId}/purchases")
    public List<UserPurchaseView> ofUser(@PathVariable("userId") int userId, Page page) {
        return search(userId, null, page).map(UserPurchaseView::of).toList();
    }

    @GetMapping(INTERNAL + "/admin/purchases")
    public List<AdminPurchaseView> all(@RequestParam(name = "user_id", required = false) Integer userId,
                                       @RequestParam(name = "movie_id", required = false) Integer movieId, Page page) {
        return search(userId, movieId, page).map(AdminPurchaseView::of).toList();
    }

    @GetMapping(INTERNAL + "/admin/reports/sales")
    public SalesSummary sales() {
        return findSales.summary();
    }

    @GetMapping(INTERNAL + "/admin/reports/by-movie")
    public MovieSalesView byMovie() {
        return new MovieSalesView(findSales.byMovie(), "COP");
    }

    @GetMapping(INTERNAL + "/admin/reports/by-date")
    public SalesView byDate(@RequestParam(name = "period", defaultValue = "daily") String period) {
        return new SalesView(findSales.byPeriod(parse(Period.class, period)), period, "COP");
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "healthy", "service", "booking-service", "runtime", "spring");
    }

    private Stream<Purchase> search(Integer userId, Integer movieId, Page page) {
        final PurchaseStatus status = page.status() == null ? null : parse(PurchaseStatus.class, page.status());
        return findPurchases.search(new PurchaseFilter(userId, movieId, status, page.skip() == null ? 0 : Math.max(page.skip(), 0),
                page.limit() == null ? 20 : Math.clamp(page.limit(), 1, MAX_PAGE))).stream();
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value) {
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BookingException(Reason.MALFORMED, "Valor inválido: " + value);
        }
    }

    public record Viewer(boolean hasUsedTicket, String firstName) { }

    public record Page(Integer skip, Integer limit, String status) { }
}
