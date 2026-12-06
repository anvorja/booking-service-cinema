package co.cinemaplus.booking.clients;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BackoffTest {
    private static final int SAMPLES = 200;

    @Test
    void theWait_shouldBeRandomAndGrowUpToACap() {
        for (int retry = 1; retry <= 6; retry++) {
            final long bound = Math.min(2_000, 200L << (retry - 1));
            final Set<Long> waits = new HashSet<>();
            for (int i = 0; i < SAMPLES; i++) {
                waits.add(Backoff.waitBefore(retry));
            }
            assertThat(waits).allSatisfy(wait -> assertThat(wait).isBetween(0L, bound));
            assertThat(waits).as("no todos los clientes esperan lo mismo").hasSizeGreaterThan(1);
        }
    }

    @Test
    void onlyAConnectionThatNeverOpened_shouldCountAsNotSent() {
        assertThat(Backoff.notSent(new ConnectException("rechazada"))).isTrue();
        assertThat(Backoff.notSent(new HttpConnectTimeoutException("sin conexión"))).isTrue();
        assertThat(Backoff.notSent(new HttpTimeoutException("sin respuesta"))).isFalse();
        assertThat(Backoff.notSent(new IOException("cortada a mitad"))).isFalse();
    }

    @Test
    void withoutTimeLeft_shouldNotWaitForAnotherAttempt() {
        final Backoff.Deadline spent = Backoff.Deadline.after(Duration.ZERO);

        assertThat(Backoff.pause(1, spent)).isFalse();
        assertThat(spent.cap(Duration.ofSeconds(15))).isEmpty();
    }

    @Test
    void eachAttempt_shouldOnlyUseTheTimeLeft() {
        final Backoff.Deadline deadline = Backoff.Deadline.after(Duration.ofSeconds(3));

        assertThat(deadline.cap(Duration.ofSeconds(15)).orElseThrow()).isLessThanOrEqualTo(Duration.ofSeconds(3));
        assertThat(deadline.cap(Duration.ofSeconds(1)).orElseThrow()).isEqualTo(Duration.ofSeconds(1));
    }
}
