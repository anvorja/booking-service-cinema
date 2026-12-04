package co.cinemaplus.booking.model.purchase;

/** Copia local de la película; su dueño es admin-service. */
public record Movie(int id, String title, String genre, Integer duration, String rating, double price,
                    int availableTickets, String posterUrl) { }
