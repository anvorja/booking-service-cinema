package co.cinemaplus.booking.model.purchase;

import java.time.OffsetDateTime;

public record Ticket(int id, int purchaseId, String code, String seat, TicketStatus status, OffsetDateTime createdAt) { }
