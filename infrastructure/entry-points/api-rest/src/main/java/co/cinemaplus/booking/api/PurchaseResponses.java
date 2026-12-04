package co.cinemaplus.booking.api;

import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.PriceLine;
import co.cinemaplus.booking.model.purchase.PricePolicy;
import co.cinemaplus.booking.model.purchase.Product;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.Ticket;
import co.cinemaplus.booking.model.purchase.TicketStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class PurchaseResponses {
    private static final String CURRENCY = "COP";
    private static final String HIDDEN = "****";
    private static final List<String> PAYMENT_FIELDS = List.of("status", "payment_expires_at", "payment_reference",
            "payment_method_type", "bank_name", "transaction_id", "failure_reason", "refund_status", "refund_detail");

    private PurchaseResponses() { }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static List<TicketView> ticketViews(Purchase purchase) {
        return purchase.tickets().stream().map(TicketView::of).toList();
    }

    private static Map<String, Object> summarize(Purchase purchase) {
        final Map<String, Object> summary = new LinkedHashMap<>();
        PAYMENT_FIELDS.forEach(field -> summary.put(field, purchase.payment().get(field)));
        summary.put("payment_method", purchase.payment().getOrDefault("payment_method", "wompi"));
        summary.put("last_four", purchase.payment().getOrDefault("last_four", HIDDEN));
        summary.put("total_amount", purchase.total());
        summary.put("currency", CURRENCY);
        return summary;
    }

    record TicketView(int id, String ticketCode, String seatNumber, String status, OffsetDateTime createdAt, boolean isActive) {
        static TicketView of(Ticket ticket) {
            return new TicketView(ticket.id(), ticket.code(), ticket.seat(), lower(ticket.status()), ticket.createdAt(),
                    ticket.status() == TicketStatus.ACTIVE);
        }
    }

    record LineView(String kind, String code, String description, int unitPrice, int quantity, int lineTotal) {
        static LineView of(PriceLine line) {
            return new LineView(lower(line.kind()), line.code(), line.description(), line.unitPrice(), line.quantity(), line.total());
        }
    }

    record QuoteView(List<LineView> lines, int total, String currency) {
        static QuoteView of(List<PriceLine> lines) {
            return new QuoteView(lines.stream().map(LineView::of).toList(), lines.stream().mapToInt(PriceLine::total).sum(), CURRENCY);
        }
    }

    record PricingView(int movieId, Map<String, Integer> ticketPrices, List<String> preferentialRows, int serviceFeeWithConcessions,
                       List<Product> concessions, String currency) {
        static PricingView of(Movie movie, PricePolicy prices, List<Product> menu) {
            return new PricingView(movie.id(), Map.of("general", prices.general(movie), "preferential", prices.preferential(movie)),
                    prices.preferentialRows().stream().sorted().toList(), prices.serviceFee(), menu, CURRENCY);
        }
    }

    record PurchaseView(int id, int userId, int movieId, int quantity, double totalAmount, String status, OffsetDateTime createdAt,
                        boolean isConfirmed, String movieTitle, String userFullName, List<TicketView> tickets, List<LineView> lines,
                        Map<String, Object> paymentSummary, LocalDate showDate, String showTime, Integer showtimeId) {
        static PurchaseView of(Purchase purchase) {
            return new PurchaseView(purchase.id(), purchase.buyer().id(), purchase.movie().id(), purchase.quantity(),
                    purchase.total(), lower(purchase.status()), purchase.createdAt(), purchase.is(PurchaseStatus.CONFIRMED),
                    purchase.movie().title(), purchase.buyer().fullName(), ticketViews(purchase),
                    purchase.lines().stream().map(LineView::of).toList(), summarize(purchase), purchase.show().date(),
                    purchase.show().time(), purchase.show().id());
        }
    }

    record PurchaseRow(int id, String movieTitle, int quantity, double totalAmount, String status, OffsetDateTime createdAt,
                       int ticketsCount) {
        static PurchaseRow of(Purchase purchase) {
            return new PurchaseRow(purchase.id(), purchase.movie().title(), purchase.quantity(), purchase.total(),
                    lower(purchase.status()), purchase.createdAt(), purchase.tickets().size());
        }
    }

    /** Para user-service. */
    record UserPurchaseView(int id, int movieId, MovieInfo movie, int quantity, double totalAmount, String status,
                            Map<String, Object> paymentInfo, List<TicketView> tickets, OffsetDateTime createdAt, LocalDate showDate,
                            String showTime) {
        static UserPurchaseView of(Purchase purchase) {
            return new UserPurchaseView(purchase.id(), purchase.movie().id(), MovieInfo.of(purchase.movie()), purchase.quantity(),
                    purchase.total(), lower(purchase.status()), purchase.payment(), ticketViews(purchase), purchase.createdAt(),
                    purchase.show().date(), purchase.show().time());
        }
    }

    record MovieInfo(int id, String title, String genre, Integer duration, String posterUrl) {
        static MovieInfo of(Movie movie) {
            return new MovieInfo(movie.id(), movie.title(), movie.genre(), movie.duration(), movie.posterUrl());
        }
    }

    /** Para admin-service. */
    record AdminPurchaseView(int id, int userId, int movieId, String movieTitle, String userFullName, UserInfo user, MovieInfo movie,
                             int quantity, double totalAmount, String status, boolean isConfirmed, OffsetDateTime createdAt,
                             List<TicketView> tickets, Map<String, Object> paymentSummary) {
        static AdminPurchaseView of(Purchase purchase) {
            return new AdminPurchaseView(purchase.id(), purchase.buyer().id(), purchase.movie().id(), purchase.movie().title(),
                    purchase.buyer().fullName(), UserInfo.of(purchase.buyer()), MovieInfo.of(purchase.movie()), purchase.quantity(),
                    purchase.total(), lower(purchase.status()), purchase.is(PurchaseStatus.CONFIRMED), purchase.createdAt(),
                    ticketViews(purchase), Map.of("last_four", purchase.payment().getOrDefault("last_four", HIDDEN),
                            "total_amount", purchase.total(), "currency", CURRENCY));
        }
    }

    record UserInfo(int id, String firstName, String lastName, String email) {
        static UserInfo of(Buyer buyer) {
            return new UserInfo(buyer.id(), buyer.firstName(), buyer.lastName(), buyer.email());
        }
    }

    record SalesView(List<?> items, String periodType, String currency) { }

    record MovieSalesView(List<?> items, String currency) { }
}
