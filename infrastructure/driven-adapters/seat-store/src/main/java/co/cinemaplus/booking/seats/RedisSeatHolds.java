package co.cinemaplus.booking.seats;

import co.cinemaplus.booking.model.purchase.CheckoutPolicy;
import co.cinemaplus.booking.model.purchase.gateways.SeatHolds;
import java.util.Collection;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** Las mismas claves que la versión en Python. */
@Component
public class RedisSeatHolds implements SeatHolds {
    private static final Logger log = LoggerFactory.getLogger(RedisSeatHolds.class);
    private static final RedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end return 0", Long.class);

    private final StringRedisTemplate redis;
    private final CheckoutPolicy policy;

    public RedisSeatHolds(StringRedisTemplate redis, CheckoutPolicy policy) {
        this.redis = redis;
        this.policy = policy;
    }

    @Override
    public boolean isAvailable() {
        try {
            redis.hasKey("ping");
            return true;
        } catch (DataAccessException e) {
            log.warn("Redis no responde: no se venden boletas | {}", e.toString());
            return false;
        }
    }

    @Override
    public boolean hold(int showtimeId, String seat, int orderId) {
        return Boolean.TRUE.equals(
                redis.opsForValue().setIfAbsent(key(showtimeId, seat), String.valueOf(orderId), policy.seatHold()));
    }

    @Override
    public void release(int showtimeId, Collection<String> seats, int orderId) {
        try {
            seats.forEach(seat -> redis.execute(RELEASE, List.of(key(showtimeId, seat)), String.valueOf(orderId)));
        } catch (DataAccessException e) {
            log.error("Sillas sin soltar, vencen solas | order_id={} | {}", orderId, e.toString());
        }
    }

    private static String key(int showtimeId, String seat) {
        return "seat:hold:%d:%s".formatted(showtimeId, seat);
    }
}
