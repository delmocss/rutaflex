package com.rutaflex.api.job;

import java.time.Duration;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Acceso a la tabla {@code outbox_event}. {@link #add} debe llamarse dentro de la transaccion del cambio que origina el mensaje. */
@Repository
class OutboxRepository {

    /** Un mensaje pendiente de entregar. */
    record Pending(long id, String topic, String key, String payload) {
    }

    private final JdbcClient jdbc;

    OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void add(String topic, String key, String payload) {
        jdbc.sql("INSERT INTO outbox_event (topic, message_key, payload) VALUES (:topic, :key, :payload)")
                .param("topic", topic)
                .param("key", key)
                .param("payload", payload)
                .update();
    }

    /**
     * Los pendientes mas antiguos, bloqueados para esta transaccion. {@code SKIP LOCKED}: si hubiera dos
     * instancias de la API, cada una coge filas distintas en vez de esperarse o enviar las mismas dos veces.
     */
    List<Pending> lockPending(int limit) {
        return jdbc.sql("""
                        SELECT id, topic, message_key, payload FROM outbox_event
                        WHERE sent_at IS NULL ORDER BY id LIMIT :limit FOR UPDATE SKIP LOCKED""")
                .param("limit", limit)
                .query((rs, row) -> new Pending(rs.getLong("id"), rs.getString("topic"),
                        rs.getString("message_key"), rs.getString("payload")))
                .list();
    }

    void markSent(long id) {
        jdbc.sql("UPDATE outbox_event SET sent_at = now(), attempts = attempts + 1, last_error = NULL WHERE id = :id")
                .param("id", id)
                .update();
    }

    void markFailedAttempt(long id, String error) {
        jdbc.sql("UPDATE outbox_event SET attempts = attempts + 1, last_error = :error WHERE id = :id")
                .param("id", id)
                .param("error", error == null ? null : error.substring(0, Math.min(error.length(), 500)))
                .update();
    }

    int countPending() {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE sent_at IS NULL").query(Integer.class).single();
    }

    /** Borra lo ya entregado hace mas de {@code retention}; devuelve cuantas filas. */
    int purgeSent(Duration retention) {
        return jdbc.sql("DELETE FROM outbox_event WHERE sent_at IS NOT NULL AND sent_at < now() - make_interval(secs => :secs)")
                .param("secs", retention.toSeconds())
                .update();
    }
}
