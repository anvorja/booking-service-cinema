package co.cinemaplus.booking.events;

import co.cinemaplus.booking.events.Outbox.OutboxEvent;
import co.cinemaplus.booking.kafka.KafkaConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Publica la outbox en orden y reintenta con Kafka caído. Un evento puede repetirse, nunca perderse. */
@Component
public class OutboxPublisher implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final String NOT_PUBLISHED = "No se pudo publicar en Kafka, se reintenta: {}";
    private static final int BATCH = 500;
    private static final long POLL_SECONDS = 3;
    private static final long SEND_SECONDS = 15;
    private static final JsonMapper JSON = JsonMapper.shared();

    private final Outbox outbox;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final KafkaConnection connection;
    private final AtomicReference<Thread> worker = new AtomicReference<>();

    public OutboxPublisher(Outbox outbox, KafkaTemplate<String, String> kafka, TransactionTemplate transaction,
                           KafkaConnection connection) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.transaction = transaction;
        this.connection = connection;
    }

    @Override
    public void start() {
        if (connection.isConfigured()) {
// Se registra antes de arrancar: si no, el hilo puede creer que ya lo detuvieron y terminar.
            final Thread thread = Thread.ofPlatform().name("outbox").daemon().unstarted(this::run);
            worker.set(thread);
            thread.start();
        }
    }

    /** Espera a que termine el envío en curso, para no repetirlo al arrancar otra versión. */
    @Override
    public void stop() {
        final Thread current = worker.getAndSet(null);
        if (current != null) {
            current.interrupt();
            try {
                current.join(TimeUnit.SECONDS.toMillis(SEND_SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return worker.get() != null;
    }

    private void run() {
        while (isRunning()) {
            try {
                final Integer sent = transaction.execute(status -> publishPending());
                if (sent == null || sent < BATCH) {
                    outbox.await(POLL_SECONDS);
                }
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                log.error("No se pudo revisar la outbox, se reintenta", e);
                pause();
            }
        }
    }

    private int publishPending() {
        final List<OutboxEvent> events = outbox.lock() ? outbox.next(BATCH) : List.of();
        final List<Future<?>> sending = send(events);
        int sent = 0;
        while (sent < sending.size() && isConfirmed(events.get(sent), sending.get(sent))) {
            sent++;
        }
        return sent;
    }

    /** Los envía en orden, sin esperar la confirmación de uno para mandar el siguiente. */
    private List<Future<?>> send(List<OutboxEvent> events) {
        final List<Future<?>> sending = new ArrayList<>();
        try {
            for (final OutboxEvent event : events) {
                sending.add(kafka.send(record(event)));
            }
        } catch (KafkaException e) {
            log.error(NOT_PUBLISHED, e.toString());
        }
        return sending;
    }

    /** Con la traza guardada como encabezados: el consumidor la continúa. */
    static ProducerRecord<String, String> record(OutboxEvent event) {
        final RecordHeaders headers = new RecordHeaders();
        if (event.traceContext() != null) {
            JSON.readTree(event.traceContext()).properties()
                    .forEach(header -> headers.add(header.getKey(), header.getValue().asString().getBytes(StandardCharsets.UTF_8)));
        }
        return new ProducerRecord<>(event.topic(), null, keyOf(event.payload()), event.payload(), headers);
    }

    /**
     * Los eventos de una compra llevan su id como clave: caen en la misma partición y Kafka los entrega en el orden en
     * que se publicaron. Los de la cola de errores no llevan.
     */
    static String keyOf(String payload) {
        final JsonNode event = JSON.readTree(payload);
        for (final JsonNode id : List.of(event.path("order_id"), event.path("order_context").path("order_id"),
                event.path("purchase_id"))) {
            if (id.isNumber() || id.isString()) {
                return id.asString();
            }
        }
        return null;
    }

    private boolean isConfirmed(OutboxEvent event, Future<?> sending) {
        try {
            sending.get(SEND_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException e) {
            log.error(NOT_PUBLISHED, e.toString());
            return false;
        }
        outbox.markPublished(event);
        log.info("Evento publicado | topic={} | id={}", event.topic(), event.id());
        return true;
    }

    private void pause() {
        try {
            outbox.await(POLL_SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
