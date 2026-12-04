package co.cinemaplus.booking.model.purchase;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** Lo que los demás servicios necesitan saber de una compra. payment-service lo devuelve con el resultado. */
public record OrderContext(int orderId, int userId, String userEmail, String customerName, int movieId, String movieTitle,
                           String movieGenre, Integer movieDuration, String movieRating, int quantity, double totalAmount,
                           OffsetDateTime purchaseCreatedAt, LocalDate showDate, String showTime, Integer showtimeId,
                           String theaterName, String theaterLocation, String showFormat, List<TicketSlip> tickets) {

    public static OrderContext of(Purchase purchase, Showtime showtime, List<TicketSlip> tickets) {
        final Buyer buyer = purchase.buyer();
        final Movie movie = purchase.movie();
        final Show show = purchase.show();
        return new OrderContext(purchase.id(), buyer.id(), buyer.email(), buyer.fullName(), movie.id(), movie.title(),
                movie.genre(), movie.duration(), movie.rating(), purchase.quantity(), purchase.total(), purchase.createdAt(),
                show.date(), show.time(), show.id(), showtime == null ? null : showtime.theaterName(),
                showtime == null ? null : showtime.theaterLocation(), showtime == null ? null : showtime.format(), tickets);
    }

    public List<String> seats() {
        return tickets.stream().filter(TicketSlip::hasSeat).map(TicketSlip::seat).toList();
    }
}
