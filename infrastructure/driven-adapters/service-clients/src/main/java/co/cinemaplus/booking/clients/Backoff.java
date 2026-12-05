package co.cinemaplus.booking.clients;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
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

    static void pause(int retry) {
        try {
            Thread.sleep(waitBefore(retry));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
