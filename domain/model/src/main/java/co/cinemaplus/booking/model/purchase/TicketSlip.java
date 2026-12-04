package co.cinemaplus.booking.model.purchase;

/** Boleta de una compra sin pagar: se emite con este código cuando se paga. */
public record TicketSlip(String code, String seat, String status) {
    private static final String WITHOUT_SEAT = "GENERAL-";

    public static TicketSlip of(String code, String seat) {
        return new TicketSlip(code, seat, TicketStatus.ACTIVE.name());
    }

    public static TicketSlip withoutSeat(String code, int number) {
        return of(code, WITHOUT_SEAT + number);
    }

    public boolean hasSeat() {
        return !seat.startsWith(WITHOUT_SEAT);
    }
}
