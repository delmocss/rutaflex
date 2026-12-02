package com.rutaflex.api.job;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Entrega a Kafka los mensajes del outbox. Entrega <b>al menos una vez</b>: si el proceso muere despues de
 * enviar y antes de confirmar en la base de datos, el mensaje se reenvia; el optimizador ignora los duplicados
 * (consumidor idempotente). Si Kafka no responde, la fila queda pendiente y se reintenta en la vuelta siguiente:
 * la peticion del cliente ya se acepto (202) y no se pierde. Si Kafka no vuelve en un rato, el vigilante de
 * trabajos ({@link JobReaper}) marca el trabajo FAILED, y su resultado, si llegara tarde, se ignora.
 *
 * <p>Se envia en orden y se para en el primer fallo: con Kafka caido no se hace esperar al timeout a cada fila.
 */
@Component
@ConditionalOnProperty(name = "rutaflex.outbox.enabled", havingValue = "true", matchIfMissing = true)
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 50;
    private static final long CONFIRMATION_SECONDS = 10;

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final Duration retention;
    private final Counter published;

    OutboxRelay(OutboxRepository outbox, KafkaTemplate<String, String> kafka,
                PlatformTransactionManager transactionManager, MeterRegistry registry,
                @Value("${rutaflex.outbox.retention:1d}") Duration retention) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.transaction = new TransactionTemplate(transactionManager);
        this.retention = retention;
        this.published = Counter.builder("rutaflex.outbox.published")
                .description("Mensajes del outbox entregados a Kafka").register(registry);
        Gauge.builder("rutaflex.outbox.pending", outbox, OutboxRepository::countPending)
                .description("Mensajes del outbox todavia sin entregar").register(registry);
    }

    @Scheduled(fixedDelayString = "${rutaflex.outbox.poll-interval:500ms}")
    void relay() {
        try {
            transaction.executeWithoutResult(status -> deliver());
        } catch (RuntimeException e) {
            // Base de datos caida, etc.: se reintenta en la vuelta siguiente. Nunca debe matar el planificador.
            log.warn("Outbox relay round failed: {}", e.toString());
        }
    }

    private void deliver() {
        List<OutboxRepository.Pending> batch = outbox.lockPending(BATCH);
        for (OutboxRepository.Pending message : batch) {
            try {
                kafka.send(message.topic(), message.key(), message.payload()).get(CONFIRMATION_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                outbox.markFailedAttempt(message.id(), "interrupted");
                return;
            } catch (ExecutionException | TimeoutException | RuntimeException e) {
                outbox.markFailedAttempt(message.id(), e.toString());
                log.warn("Outbox message {} ({}) not delivered yet: {}", message.id(), message.topic(), e.toString());
                return;
            }
            outbox.markSent(message.id());
            published.increment();
        }
    }

    /** Los mensajes ya entregados no hacen falta mas que un tiempo (para poder investigar); luego se borran. */
    @Scheduled(fixedDelayString = "${rutaflex.outbox.purge-interval:1h}", initialDelayString = "${rutaflex.outbox.purge-interval:1h}")
    void purge() {
        try {
            int removed = outbox.purgeSent(retention);
            if (removed > 0) {
                log.info("Outbox: {} delivered messages purged", removed);
            }
        } catch (RuntimeException e) {
            log.warn("Outbox purge failed: {}", e.toString());
        }
    }
}
