package co.cinemaplus.booking.usecase.validateticket;

import co.cinemaplus.booking.model.exceptions.ConflictException;
import co.cinemaplus.booking.model.exceptions.NotAllowedException;
import co.cinemaplus.booking.model.exceptions.NotFoundException;
import java.time.Clock;
import java.time.OffsetDateTime;

import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.Ticket;
import co.cinemaplus.booking.model.purchase.TicketStatus;
import co.cinemaplus.booking.model.purchase.gateways.BookingEvents;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import co.cinemaplus.booking.model.purchase.gateways.TicketRepository;
import co.cinemaplus.booking.model.purchase.gateways.UnitOfWork;

/** Valida una boleta en la entrada. */
public class ValidateTicketUseCase {
    private final TicketRepository tickets;
    private final PurchaseRepository purchases;
    private final BookingEvents events;
    private final UnitOfWork unitOfWork;
    private final Clock clock;

    public ValidateTicketUseCase(TicketRepository tickets, PurchaseRepository purchases, BookingEvents events,
                                 UnitOfWork unitOfWork, Clock clock) {
        this.tickets = tickets;
        this.purchases = purchases;
        this.events = events;
        this.unitOfWork = unitOfWork;
        this.clock = clock;
    }

    public Ticket validate(String code, Buyer staff) {
        if (!staff.isStaff()) {
            throw new NotAllowedException("Solo administradores o empleados de sala pueden validar boletos.");
        }
        final Ticket ticket = unitOfWork.execute(() -> use(code, staff));
        if (ticket.status() == TicketStatus.CANCELLED) {
            throw conflict("El asiento %s ya fue utilizado con otra boleta. Esta boleta ha sido invalidada por duplicidad."
                    .formatted(ticket.seat()));
        }
        return ticket;
    }

    private Ticket use(String code, Buyer staff) {
        // Se bloquea la compra: pueden estar reembolsándola justo ahora.
        final boolean confirmed = purchases.lock(find(code).purchaseId())
                .filter(purchase -> purchase.is(PurchaseStatus.CONFIRMED)).isPresent();
        final Ticket ticket = find(code);
        check(ticket, confirmed);
        if (tickets.isSeatUsed(ticket)) {
            return change(ticket, TicketStatus.CANCELLED);
        }
        events.ticketValidated(ticket, staff, OffsetDateTime.now(clock));
        return change(ticket, TicketStatus.USED);
    }

    private Ticket find(String code) {
        return tickets.find(code).orElseThrow(() -> new NotFoundException("Boleto no encontrado."));
    }

    private static void check(Ticket ticket, boolean confirmed) {
        if (ticket.status() == TicketStatus.USED) {
            throw conflict("El boleto ya fue utilizado.");
        }
        if (ticket.status() == TicketStatus.CANCELLED) {
            throw conflict("El boleto está cancelado y no es válido.");
        }
        if (!confirmed) {
            throw conflict("El boleto pertenece a una compra que no está confirmada.");
        }
    }

    private Ticket change(Ticket ticket, TicketStatus status) {
        tickets.update(ticket, status);
        return new Ticket(ticket.id(), ticket.purchaseId(), ticket.code(), ticket.seat(), status, ticket.createdAt());
    }

    private static ConflictException conflict(String message) {
        return new ConflictException(message);
    }
}
