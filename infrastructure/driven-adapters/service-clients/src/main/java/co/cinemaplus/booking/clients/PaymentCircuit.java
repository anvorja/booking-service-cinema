package co.cinemaplus.booking.clients;

import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Con payment-service caído, deja de insistir un minuto. Lo comparten todas las copias, también las de Python. */
@Component
public class PaymentCircuit {
    private static final Logger log = LoggerFactory.getLogger(PaymentCircuit.class);
    private static final String FAILURES = "cb:payment:failures";
    private static final String OPEN_UNTIL = "cb:payment:open_until";
    private static final int THRESHOLD = 3;
    private static final int RECOVERY_SECONDS = 60;

    private final StringRedisTemplate redis;
    private final Clock clock;

    public PaymentCircuit(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    boolean isOpen() {
        try {
            final String until = redis.opsForValue().get(OPEN_UNTIL);
            return until != null && clock.instant().getEpochSecond() < Long.parseLong(until);
        } catch (DataAccessException e) {
            log.warn("Redis no responde: el circuito queda cerrado");
            return false;
        }
    }

    void succeeded() {
        try {
            redis.delete(List.of(FAILURES, OPEN_UNTIL));
        } catch (DataAccessException e) {
            log.warn("No se pudo cerrar el circuito");
        }
    }

    void failed() {
        try {
            final Long failures = redis.opsForValue().increment(FAILURES);
            if (failures != null && failures >= THRESHOLD) {
                redis.opsForValue().set(OPEN_UNTIL, String.valueOf(clock.instant().getEpochSecond() + RECOVERY_SECONDS));
                log.error("payment-service falla: se deja de insistir {} s", RECOVERY_SECONDS);
            }
        } catch (DataAccessException e) {
            log.warn("No se pudo anotar el fallo de payment-service");
        }
    }
}
