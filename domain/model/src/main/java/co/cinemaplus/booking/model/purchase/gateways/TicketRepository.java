package co.cinemaplus.booking.model.purchase.gateways;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.SeatQuery;
import co.cinemaplus.booking.model.purchase.Ticket;
import co.cinemaplus.booking.model.purchase.TicketSlip;
import co.cinemaplus.booking.model.purchase.TicketStatus;

public interface TicketRepository {
    boolean isCodeFree(String code);

    /** Lanza un CONFLICT si otra compra ya tiene una de las sillas. */
    void issue(Purchase purchase, List<TicketSlip> slips);

    /** Sillas de la función de la compra que ya tienen boleta de otra persona. */
    List<String> findSold(Purchase purchase, Collection<String> seats);

    List<String> findSold(int showtimeId, Collection<String> seats);

    List<String> findOccupied(SeatQuery query);

    Optional<Ticket> find(String code);

    void update(Ticket ticket, TicketStatus status);

    void cancelAll(int purchaseId);

    /** Otra boleta de la misma silla y función ya entró. */
    boolean isSeatUsed(Ticket ticket);

    boolean hasUsedTicket(int buyerId, int movieId);
}
