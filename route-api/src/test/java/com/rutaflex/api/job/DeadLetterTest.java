package com.rutaflex.api.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rutaflex.api.AbstractApiTest;
import com.rutaflex.events.OptimizationFailed;
import com.rutaflex.events.Topics;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Un mensaje legible que no se puede guardar (aqui, la base de datos falla siempre) se reintenta y, agotados los
 * reintentos, va al dead letter; los mensajes siguientes se siguen procesando.
 */
// Grupo propio y contexto cerrado al acabar: los contextos de Spring en cache comparten el broker, y con el grupo
// por defecto otro contexto sano consumiria el mensaje antes que este (que es el unico preparado para fallar).
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {"rutaflex.kafka.retry-max-elapsed=3s", "spring.kafka.consumer.group-id=dead-letter-test"})
class DeadLetterTest extends AbstractApiTest {

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    ObjectMapper json;

    @Autowired
    MeterRegistry registry;

    @MockitoSpyBean
    OptimizationJobRepository jobs;

    private UUID insertJob() {
        UUID warehouse = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouse (id, name, address, location) VALUES (?, 'W', 'A', "
                + "ST_SetSRID(ST_MakePoint(-3.65, 40.19), 4326)::geography)", warehouse);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO optimization_job (id, warehouse_id, delivery_date, status) "
                + "VALUES (?, ?, '2026-12-14', 'QUEUED')", id, warehouse);
        return id;
    }

    @Test
    void aMessageThatKeepsFailingEndsUpInTheDeadLetterTopicAndTheNextOnesAreStillProcessed() throws Exception {
        UUID poisoned = insertJob();
        // Solo falla para este trabajo; los mensajes antiguos del topic (de otros tests) se procesan con normalidad.
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("db down"))
                .when(jobs).markFailed(eq(poisoned), any());
        kafka.send(Topics.OPTIMIZATION_FAILED, poisoned.toString(),
                json.writeValueAsString(new OptimizationFailed(poisoned, "boom", 3))).get();

        var dead = awaitMessageWithKey(Topics.deadLetterOf(Topics.OPTIMIZATION_FAILED), poisoned.toString());

        assertThat(dead.value()).contains("boom");
        assertThat(new String(dead.headers().lastHeader("kafka_dlt-exception-message").value()))
                .contains("db down");
        assertThat(registry.get("rutaflex.kafka.dead.lettered").tag("topic", Topics.OPTIMIZATION_FAILED).counter()
                .count()).isGreaterThanOrEqualTo(1.0);

        // Recuperada la base de datos, el siguiente mensaje (otro trabajo) se aplica con normalidad.
        UUID healthy = insertJob2();
        kafka.send(Topics.OPTIMIZATION_FAILED, healthy.toString(),
                json.writeValueAsString(new OptimizationFailed(healthy, "later", 1))).get();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT status FROM optimization_job WHERE id = ?", String.class, healthy)).isEqualTo("FAILED"));
    }

    private UUID insertJob2() {
        UUID warehouse = jdbc.queryForObject("SELECT id FROM warehouse LIMIT 1", UUID.class);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO optimization_job (id, warehouse_id, delivery_date, status) "
                + "VALUES (?, ?, '2026-12-15', 'QUEUED')", id, warehouse);
        return id;
    }
}
