package co.cinemaplus.booking.usecase.findpurchases;

import java.util.List;
import java.util.Optional;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseFilter;
import co.cinemaplus.booking.model.purchase.SeatQuery;
import co.cinemaplus.booking.model.purchase.gateways.Directory;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import co.cinemaplus.booking.model.purchase.gateways.TicketRepository;

/** Consultas de compras y sillas. */
public class FindPurchasesUseCase {
    private final PurchaseRepository purchases;
    private final TicketRepository tickets;
    private final Directory directory;

    public FindPurchasesUseCase(PurchaseRepository purchases, TicketRepository tickets, Directory directory) {
        this.purchases = purchases;
        this.tickets = tickets;
        this.directory = directory;
    }

    public Buyer buyer(String email) {
        return directory.findBuyer(email)
                .orElseThrow(() -> new BookingException(Reason.UNAUTHORIZED, "Could not validate credentials"));
    }

    /** Cada quien ve solo lo suyo. */
    public Purchase one(int id, Buyer buyer) {
        return purchases.find(id).filter(purchase -> purchase.buyer().id() == buyer.id())
                .orElseThrow(() -> new BookingException(Reason.NOT_FOUND, "Compra no encontrada"));
    }

    public List<Purchase> search(PurchaseFilter filter) {
        return purchases.search(filter);
    }

    public List<String> occupiedSeats(SeatQuery query) {
        return tickets.findOccupied(query);
    }

    /** Quien ya entró a ver la película puede opinar. Vacío si la persona no existe. */
    public Optional<Buyer> anyBuyer(String email) {
        return directory.findAnyBuyer(email);
    }

    public boolean hasSeen(Buyer buyer, int movieId) {
        return tickets.hasUsedTicket(buyer.id(), movieId);
    }
}
