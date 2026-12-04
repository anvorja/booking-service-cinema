package co.cinemaplus.booking.usecase.holdseats;

import java.util.ArrayList;
import java.util.List;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Cart;
import co.cinemaplus.booking.model.purchase.gateways.Catalog;
import co.cinemaplus.booking.model.purchase.gateways.SeatHolds;
import co.cinemaplus.booking.model.purchase.gateways.TicketRepository;

/** Comprueba las sillas elegidas y las retiene mientras se paga. */
public class HoldSeatsUseCase {
    private static final String AVAILABLE = "available";

    private final TicketRepository tickets;
    private final Catalog catalog;
    private final SeatHolds holds;

    public HoldSeatsUseCase(TicketRepository tickets, Catalog catalog, SeatHolds holds) {
        this.tickets = tickets;
        this.catalog = catalog;
        this.holds = holds;
    }

    /** Se rechaza antes de cobrar: si no, habría que devolver el dinero. */
    public void hold(Cart cart, int showtimeId, int orderId) {
        rejectSold(tickets.findSold(showtimeId, cart.seats()));
        catalog.findSeats(cart.movieId(), showtimeId).ifPresent(map -> cart.seats().forEach(seat -> check(seat, map.get(seat))));
        final List<String> held = new ArrayList<>();
        for (final String seat : cart.seats()) {
            if (!holds.hold(showtimeId, seat, orderId)) {
                holds.release(showtimeId, held, orderId);
                throw conflict("El asiento %s acaba de ser reservado por otro usuario. Selecciona otro.".formatted(seat));
            }
            held.add(seat);
        }
    }

    private static void rejectSold(List<String> sold) {
        if (sold.size() == 1) {
            throw conflict("La silla %s ya está vendida. Elige otra.".formatted(sold.getFirst()));
        }
        if (!sold.isEmpty()) {
            throw conflict("Las sillas %s ya están vendidas. Elige otras.".formatted(String.join(", ", sold)));
        }
    }

    private static void check(String seat, String state) {
        if (state == null) {
            throw new BookingException(Reason.REJECTED, "El asiento %s no existe en esta sala.".formatted(seat));
        }
        if (!AVAILABLE.equals(state)) {
            throw conflict("El asiento %s no está disponible (estado: %s). Selecciona otro.".formatted(seat, state));
        }
    }

    private static BookingException conflict(String message) {
        return new BookingException(Reason.CONFLICT, message);
    }
}
