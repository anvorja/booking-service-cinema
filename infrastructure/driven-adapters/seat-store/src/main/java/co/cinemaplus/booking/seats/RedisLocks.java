package co.cinemaplus.booking.seats;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.gateways.Locks;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** Sin Redis no bloquea: la base y payment-service evitan los duplicados. */
@Component
public class RedisLocks implements Locks {
    private static final Logger log = LoggerFactory.getLogger(RedisLocks.class);
    /** Si la copia muere, el bloqueo se suelta solo. */
    private static final Duration LIFETIME = Duration.ofMinutes(1);
    private static final long RETRY_MS = 100;
    private static final RedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end return 0", Long.class);

    private final StringRedisTemplate redis;

    public RedisLocks(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public <T> T exclusively(String name, Duration patience, Supplier<T> action) {
        final String key = "booking:lock:" + name;
        final String owner = UUID.randomUUID().toString();
        final long deadline = System.nanoTime() + patience.toNanos();
        while (!acquire(key, owner)) {
            if (System.nanoTime() >= deadline) {
                throw new BookingException(Reason.CONFLICT, "Esta operación ya está en curso. Espera un momento.");
            }
            pause();
        }
        try {
            return action.get();
        } finally {
            release(key, owner);
        }
    }

    private boolean acquire(String key, String owner) {
        try {
            return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, owner, LIFETIME));
        } catch (DataAccessException e) {
            log.warn("Redis no responde: se sigue sin bloqueo | {}", key);
            return true;
        }
    }

    private void release(String key, String owner) {
        try {
            redis.execute(RELEASE, List.of(key), owner);
        } catch (DataAccessException e) {
            log.warn("Bloqueo sin soltar, vence solo | {}", key);
        }
    }

    private static void pause() {
        try {
            Thread.sleep(RETRY_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
