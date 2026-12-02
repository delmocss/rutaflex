package com.rutaflex.api.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rutaflex.api.AbstractApiTest;
import com.rutaflex.events.Topics;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * El outbox: pedir una optimizacion guarda el trabajo y su mensaje juntos, y el mensaje sale a Kafka aunque el
 * broker no estuviera disponible en ese momento.
 */
// El relay solo esta activo en los tests que lo necesitan, y su contexto se cierra al acabar: un relay vivo de
// otro contexto en la misma base de datos entregaria los mensajes de este test antes de poder mirarlos.
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.TestPropertySource(properties = "rutaflex.outbox.enabled=true")
class OutboxTest extends AbstractApiTest {

    @MockitoBean
    KafkaTemplate<String, String> kafka;

    @MockitoSpyBean
    OutboxRepository outbox;

    @Autowired
    MeterRegistry registry;

    private void seed() throws Exception {
        mvc.perform(post("/api/warehouses").contentType(MediaType.APPLICATION_JSON).content("""
                {"name": "A", "address": "B", "location": {"lat": 40.19, "lon": -3.65}}"""));
        String warehouse = jdbc.queryForObject("SELECT id::text FROM warehouse", String.class);
        mvc.perform(post("/api/warehouses/" + warehouse + "/vehicles").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"V\", \"capacityParcels\": 10, \"shiftStart\": \"08:00\", \"shiftEnd\": \"15:00\"}"));
        mvc.perform(post("/api/stops").contentType(MediaType.APPLICATION_JSON).content("""
                {"deliveryDate": "2026-12-14", "address": "S", "location": {"lat": 40.2, "lon": -3.7}, "parcels": 1}"""));
    }

    private void requestOptimization() throws Exception {
        mvc.perform(post("/api/optimizations").contentType(MediaType.APPLICATION_JSON)
                .content("{\"deliveryDate\": \"2026-12-14\"}")).andExpect(status().isAccepted());
    }

    private int pending() {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE sent_at IS NULL", Integer.class);
    }

    private void kafkaDown() {
        reset(kafka);
        when(kafka.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));
    }

    private void kafkaUp() {
        reset(kafka);
        when(kafka.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.<SendResult<String, String>>completedFuture(null));
    }

    @Test
    void theRequestIsAcceptedEvenIfKafkaIsDownAndTheMessageIsDeliveredWhenItComesBack() throws Exception {
        kafkaDown();
        seed();

        requestOptimization();

        // El cliente recibio 202; el trabajo esta guardado y el mensaje espera, con constancia de los intentos.
        assertThat(jdbc.queryForObject("SELECT status FROM optimization_job", String.class)).isEqualTo("QUEUED");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT attempts FROM outbox_event", Integer.class)).isGreaterThanOrEqualTo(1));
        assertThat(pending()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_error FROM outbox_event", String.class)).contains("broker down");
        assertThat(registry.get("rutaflex.outbox.pending").gauge().value()).isEqualTo(1.0);

        kafkaUp();

        await().atMost(Duration.ofSeconds(10)).until(() -> pending() == 0);
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(kafka, org.mockito.Mockito.atLeastOnce()).send(eq(Topics.OPTIMIZATION_REQUESTED), key.capture(),
                payload.capture());
        String jobId = jdbc.queryForObject("SELECT id::text FROM optimization_job", String.class);
        assertThat(key.getValue()).isEqualTo(jobId);
        assertThat(payload.getValue()).contains(jobId).contains("\"deliveryDate\":\"2026-12-14\"");
        assertThat(jdbc.queryForObject("SELECT last_error FROM outbox_event", String.class)).isNull();
    }

    @Test
    void aDeliveredMessageIsNotSentAgain() throws Exception {
        kafkaUp();
        seed();
        requestOptimization();
        await().atMost(Duration.ofSeconds(10)).until(() -> pending() == 0);

        // Varias vueltas del relay despues: sigue habiendo un unico envio.
        Thread.sleep(1500);

        verify(kafka, org.mockito.Mockito.times(1)).send(eq(Topics.OPTIMIZATION_REQUESTED), anyString(), anyString());
    }

    @Test
    void ifTheMessageCannotBeSavedTheJobIsNotSavedEither() throws Exception {
        kafkaUp();
        seed();
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("db blip"))
                .when(outbox).add(any(), any(), any());

        mvc.perform(post("/api/optimizations").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryDate\": \"2026-12-14\"}"))
                .andExpect(status().is5xxServerError());

        // Ni trabajo sin mensaje ni mensaje sin trabajo: la transaccion se deshizo entera, y reintentar es seguro.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM optimization_job", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event", Integer.class)).isZero();
    }

    @Test
    void deliveredMessagesAreEventuallyPurgedButPendingOnesAreKept() throws Exception {
        kafkaUp();
        jdbc.update("INSERT INTO outbox_event (topic, message_key, payload, sent_at) VALUES ('t','old','{}', now() - interval '3 days')");
        jdbc.update("INSERT INTO outbox_event (topic, message_key, payload, sent_at) VALUES ('t','recent','{}', now())");
        jdbc.update("INSERT INTO outbox_event (topic, message_key, payload) VALUES ('t','pending','{}')");
        kafkaDown(); // que el relay no entregue el pendiente mientras se comprueba

        int removed = outbox.purgeSent(Duration.ofDays(1));

        assertThat(removed).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT message_key FROM outbox_event ORDER BY message_key", String.class))
                .containsExactly("pending", "recent");
    }
}
