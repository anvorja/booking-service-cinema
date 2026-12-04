package co.cinemaplus.booking.model.purchase;

/** Una línea del total, con el precio del momento de la compra. */
public record PriceLine(Kind kind, String code, String description, int unitPrice, int quantity) {
    public enum Kind { TICKET, CONCESSION, SERVICE_FEE }

    public int total() {
        return unitPrice * quantity;
    }
}
