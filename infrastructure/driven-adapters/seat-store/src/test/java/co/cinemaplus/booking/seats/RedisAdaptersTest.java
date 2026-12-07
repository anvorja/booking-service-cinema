package co.cinemaplus.booking.seats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.cinemaplus.booking.model.exceptions.OperationInProgressException;
import co.cinemaplus.booking.model.purchase.CheckoutPolicy;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Retención de sillas y bloqueos contra un Redis de verdad: las mismas claves y el mismo script que en producción. */
@Testcontainers
class RedisAdaptersTest {
    private static final int REDIS_PORT = 6379;
    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(REDIS_PORT);
    private static final CheckoutPolicy POLICY = new CheckoutPolicy(Duration.ofSeconds(60), 3, Duration.ofSeconds(120),
            Duration.ofSeconds(600), Duration.ofSeconds(900));

    private static LettuceConnectionFactory connection;
    private static StringRedisTemplate redis;
    private static RedisSeatHolds holds;
    private static RedisLocks locks;

    @BeforeAll
    static void connect() {
        connection = new LettuceConnectionFactory(new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(REDIS_PORT)));
        connection.afterPropertiesSet();
        connection.start();
        redis = new StringRedisTemplate(connection);
        holds = new RedisSeatHolds(redis, POLICY);
        locks = new RedisLocks(redis);
    }

    @AfterAll
    static void close() {
        connection.destroy();
    }

    @Test
    void whenTwoPurchasesWantTheSameSeat_shouldHoldItForTheFirstOnly() {
        assertThat(holds.hold(1, "A1", 100)).isTrue();
        assertThat(holds.hold(1, "A1", 200)).isFalse();
        assertThat(redis.getExpire("seat:hold:1:A1", TimeUnit.SECONDS)).isPositive();
    }

    @Test
    void whenAnotherPurchaseReleasesTheSeat_shouldKeepItHeld() {
        holds.hold(2, "B1", 100);

        holds.release(2, List.of("B1"), 200);
        assertThat(redis.opsForValue().get("seat:hold:2:B1")).isEqualTo("100");

        holds.release(2, List.of("B1"), 100);
        assertThat(redis.hasKey("seat:hold:2:B1")).isFalse();
    }

    @Test
    void whenAnotherCopyHasTheLock_shouldGiveUpAfterItsPatience() throws Exception {
        final CountDownLatch inside = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final var holder = CompletableFuture.runAsync(() -> locks.exclusively("reconcile", Duration.ofSeconds(1), () -> {
            inside.countDown();
            await(done);
            return null;
        }));
        inside.await(5, TimeUnit.SECONDS);

        assertThatThrownBy(() -> locks.exclusively("reconcile", Duration.ofMillis(200), () -> "nunca"))
                .isInstanceOf(OperationInProgressException.class);

        done.countDown();
        holder.get(5, TimeUnit.SECONDS);
        assertThat(locks.exclusively("reconcile", Duration.ofMillis(200), () -> "ahora sí")).isEqualTo("ahora sí");
    }

    @Test
    void whenRedisAnswers_shouldReportItIsAvailable() {
        assertThat(holds.isAvailable()).isTrue();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
