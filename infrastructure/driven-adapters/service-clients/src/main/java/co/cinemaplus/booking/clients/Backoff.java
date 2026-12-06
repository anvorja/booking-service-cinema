package co.cinemaplus.booking.clients;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Reintentos de las llamadas a otros servicios. Entre intentos se espera un tiempo al azar entre 0 y una cota que se
 * duplica (jitter completo): si un servicio se cae y vuelve, sus clientes no le llegan todos en el mismo instante.
 * Es la misma regla que app/core/http.py en los servicios en Python.
 */
final class Backoff {
    static final int ATTEMPTS = 3;
    /** Una consulta se repite con estas respuestas: el servicio, o quien está delante, no pudo atenderla. */
    static final Set<Integer> RETRY_STATUS = Set.of(502, 503, 504);
    private static final long FIRST_WAIT_MS = 200;
    private static final long MAX_WAIT_MS = 2_000;
    /** Lo más que dura una operación contando intentos, esperas y turnos (decisión 10): alguien espera la respuesta. */
    static final Duration BUDGET = Duration.ofSeconds(12);

    private Backoff() {
    }

    /** Milisegundos antes del reintento número {@code retry} (el primero es 1). */
    static long waitBefore(int retry) {
        final long bound = Math.min(MAX_WAIT_MS, FIRST_WAIT_MS << (retry - 1));
        return ThreadLocalRandom.current().nextLong(bound + 1);
    }

    /** La conexión no llegó a abrirse: el otro servicio no recibió la petición, y repetir un cambio es seguro. */
    static boolean notSent(IOException failure) {
        return failure instanceof ConnectException || failure instanceof HttpConnectTimeoutException;
    }

    /** Espera antes del reintento número {@code retry}. False si ya no queda tiempo para esperar e intentar otra vez. */
    static boolean pause(int retry, Deadline deadline) {
        final long wait = waitBefore(retry);
        if (deadline.remaining().toMillis() <= wait) {
            return false;
        }
        try {
            Thread.sleep(wait);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Hasta cuándo puede seguir una operación. Cada intento usa como límite lo que le queda, nunca más. */
    record Deadline(long endNanos) {
        static Deadline after(Duration budget) {
            return new Deadline(System.nanoTime() + budget.toNanos());
        }

        Duration remaining() {
            return Duration.ofNanos(Math.max(0, endNanos - System.nanoTime()));
        }

        /** El menor entre {@code limit} y lo que queda; vacío si ya no queda nada. */
        Optional<Duration> cap(Duration limit) {
            final Duration left = remaining();
            return left.isZero() ? Optional.empty()
                    : Optional.of(left.compareTo(limit) < 0 ? left : limit);
        }
    }
}
