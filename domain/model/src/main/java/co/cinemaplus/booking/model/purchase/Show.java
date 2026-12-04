package co.cinemaplus.booking.model.purchase;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** La función de una compra. Una compra antigua puede no tener id, fecha u hora. */
public record Show(Integer id, LocalDate date, String time) {
    /** La hora de los cines: los contenedores corren en UTC. */
    private static final ZoneId CINEMA = ZoneId.of("America/Bogota");
    private static final String SHORT_TIME = "\\d:.*";

    public boolean startsBefore(OffsetDateTime moment) {
        return date != null && !date.atTime(startTime()).atZone(CINEMA).toOffsetDateTime().isAfter(moment);
    }

    /** Sin hora, o con una ilegible, se toma el final del día. */
    private LocalTime startTime() {
        if (time == null) {
            return LocalTime.MAX;
        }
        try {
            return LocalTime.parse(time.matches(SHORT_TIME) ? "0" + time : time);
        } catch (DateTimeException e) {
            return LocalTime.MAX;
        }
    }
}
