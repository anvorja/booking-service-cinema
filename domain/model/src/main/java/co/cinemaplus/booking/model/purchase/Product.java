package co.cinemaplus.booking.model.purchase;

/** Producto de comida que se compra con las boletas. */
public record Product(String code, String category, String name, String description, int price) { }
