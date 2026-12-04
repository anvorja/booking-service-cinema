package co.cinemaplus.booking.model.purchase;

/** Copia local de la persona; su dueño es auth-service. */
public record Buyer(int id, String email, String firstName, String lastName, String phone, String role) {
    public String fullName() {
        return firstName + " " + lastName;
    }

    /** Puede validar boletas en la entrada. */
    public boolean isStaff() {
        return "admin".equals(role) || "scanner".equals(role);
    }
}
