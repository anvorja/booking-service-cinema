package co.cinemaplus.booking.seats;

import co.cinemaplus.booking.model.purchase.Checkout;
import co.cinemaplus.booking.model.purchase.CheckoutPolicy;
import co.cinemaplus.booking.model.purchase.OrderContext;
import co.cinemaplus.booking.model.purchase.gateways.CheckoutStore;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** El mismo formato que la versión en Python: las dos pueden atender la misma compra. */
@Component
public class RedisCheckoutStore implements CheckoutStore {
    private static final Logger log = LoggerFactory.getLogger(RedisCheckoutStore.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final CheckoutPolicy policy;

    public RedisCheckoutStore(StringRedisTemplate redis, JsonMapper json, CheckoutPolicy policy) {
        this.redis = redis;
        this.json = json;
        this.policy = policy;
    }

    @Override
    public void save(Checkout checkout) {
        redis.opsForValue().set(key(checkout.order().orderId()), json.writeValueAsString(CheckoutData.of(checkout)),
                policy.checkoutMemory());
    }

    @Override
    public Optional<Checkout> find(int orderId) {
        final String data = redis.opsForValue().get(key(orderId));
        try {
            return Optional.ofNullable(data).map(text -> json.readValue(text, CheckoutData.class).toCheckout());
        } catch (JacksonException e) {
            log.error("Estado del cobro ilegible | order_id={}", orderId, e);
            return Optional.empty();
        }
    }

    @Override
    public void delete(int orderId) {
        try {
            redis.delete(key(orderId));
        } catch (DataAccessException e) {
            log.warn("Estado del cobro sin borrar, vence solo | order_id={}", orderId);
        }
    }

    @Override
    public boolean isInventoryReserved(int orderId) {
        return Boolean.TRUE.equals(redis.hasKey("inv:reservation:order:" + orderId));
    }

    private static String key(int orderId) {
        return "booking:pending-payment:" + orderId;
    }

    record CheckoutData(String state, OffsetDateTime createdAt, OffsetDateTime updatedAt, int attempts, OffsetDateTime lastAttemptAt,
                        OffsetDateTime paymentExpiresAt, PaymentOrder paymentRequest, OrderContext eventContext) {
        static CheckoutData of(Checkout checkout) {
            return new CheckoutData(checkout.state().name().toLowerCase(Locale.ROOT), checkout.createdAt(), OffsetDateTime.now(),
                    checkout.attempts(), checkout.lastAttemptAt(), checkout.expiresAt(),
                    new PaymentOrder("wompi", new Amount(checkout.order().totalAmount())), checkout.order());
        }

        Checkout toCheckout() {
            return new Checkout(eventContext, Checkout.State.valueOf(state.toUpperCase(Locale.ROOT)), createdAt, attempts,
                    lastAttemptAt, paymentExpiresAt);
        }
    }

    record PaymentOrder(String flow, Amount payload) { }

    record Amount(double amount) { }
}
