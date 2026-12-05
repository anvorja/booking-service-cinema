package co.cinemaplus.booking.events;

import co.cinemaplus.booking.tracing.TraceHeaders;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Eventos pendientes de publicar. Se guardan en la transacción en curso, con el cambio que anuncian. */
@Component
public class Outbox {
    private static final JsonMapper JSON = JsonMapper.shared();

    private final JdbcClient db;
    private final TraceHeaders trace;
    private final Semaphore pending = new Semaphore(0);

    public Outbox(JdbcClient db, TraceHeaders trace) {
        this.db = db;
        this.trace = trace;
    }

    /** Guarda también la traza en curso: el evento sale después, desde otro hilo, y el consumidor la continúa. */
    void add(String topic, JsonNode payload) {
        final Map<String, String> context = trace.current();
        db.sql("INSERT INTO booking_outbox (topic, payload, trace_context) VALUES (?, ?::json, ?::json)")
                .params(topic, payload.toString(), context.isEmpty() ? null : JSON.writeValueAsString(context)).update();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    pending.release();
                }
            });
        } else {
            pending.release();
        }
    }

    List<OutboxEvent> next(int limit) {
        return db.sql("""
                SELECT id, topic, payload::text AS payload, trace_context::text AS trace_context FROM booking_outbox
                WHERE published_at IS NULL ORDER BY id LIMIT ?
                """).param(limit).query(OutboxEvent.class).list();
    }

    void markPublished(OutboxEvent event) {
        db.sql("UPDATE booking_outbox SET published_at = now() WHERE id = ?").param(event.id()).update();
    }

    /** Solo un proceso publica a la vez, también frente a la versión en Python: así no se desordenan. */
    boolean lock() {
        return db.sql("SELECT pg_try_advisory_xact_lock(72004002)").query(Boolean.class).single();
    }

    void await(long seconds) throws InterruptedException {
        if (pending.tryAcquire(seconds, TimeUnit.SECONDS)) {
            pending.drainPermits();
        }
    }

    /** traceContext: los encabezados de la traza en JSON, o null si el evento no se generó dentro de una. */
    record OutboxEvent(long id, String topic, String payload, String traceContext) { }
}
