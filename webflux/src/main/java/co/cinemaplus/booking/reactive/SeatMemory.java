package co.cinemaplus.booking.reactive;

import co.cinemaplus.booking.model.purchase.OrderContext;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

@Component
public class SeatMemory {
    private static final Duration HOLD = Duration.ofMinutes(14);
    private static final Duration CHECKOUT = Duration.ofMinutes(34);

    private final ReactiveStringRedisTemplate redis;
    private final JsonMapper json;

    public SeatMemory(ReactiveStringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    Mono<Boolean> ping() {
        return redis.hasKey("ping");
    }

    Mono<Boolean> hold(int showtimeId, String seat, int orderId) {
        return redis.opsForValue().setIfAbsent(key(showtimeId, seat), String.valueOf(orderId), HOLD);
    }

    Mono<Void> release(int showtimeId, List<String> seats, int orderId) {
        return Flux.fromIterable(seats).map(seat -> key(showtimeId, seat))
                .concatMap(key -> redis.opsForValue().get(key).filter(String.valueOf(orderId)::equals).flatMap(owner -> redis.delete(key)))
                .then();
    }

    Mono<Boolean> saveCheckout(OrderContext order, OffsetDateTime now) {
        return redis.opsForValue().set("booking:pending-payment:" + order.orderId(), json.writeValueAsString(Map.of(
                "state", "awaiting_inventory", "created_at", now, "updated_at", now, "attempts", 0,
                "payment_request", Map.of("flow", "wompi", "payload", Map.of("amount", order.totalAmount())),
                "event_context", order)), CHECKOUT);
    }

    private static String key(int showtimeId, String seat) {
        return "seat:hold:%d:%s".formatted(showtimeId, seat);
    }
}
