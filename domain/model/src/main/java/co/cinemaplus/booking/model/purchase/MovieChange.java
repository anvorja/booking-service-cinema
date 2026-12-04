package co.cinemaplus.booking.model.purchase;

/** Lo que cambió de una película. Lo nulo queda como estaba. */
public record MovieChange(int id, String title, String genre, Integer duration, String rating, Double price,
                          Integer availableTickets, Integer maxCapacity, String posterUrl, Boolean active) { }
