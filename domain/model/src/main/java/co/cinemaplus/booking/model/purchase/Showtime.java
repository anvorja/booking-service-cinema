package co.cinemaplus.booking.model.purchase;

/** Una función según catalog-service. */
public record Showtime(Show show, int availableTickets, String theaterName, String theaterLocation, String format) { }
