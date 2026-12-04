package co.cinemaplus.booking.model.purchase;

/** Para compras antiguas sin función: se buscan por película, fecha y hora. */
public record SeatQuery(int showtimeId, Integer movieId, Show show) { }
