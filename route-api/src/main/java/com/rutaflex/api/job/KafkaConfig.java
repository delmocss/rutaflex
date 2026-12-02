package com.rutaflex.api.job;

import com.rutaflex.events.Topics;
import java.time.Duration;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
class KafkaConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    /**
     * Si guardar un resultado falla (por ejemplo, la base de datos está caída) se reintenta durante un minuto
     * con pausas crecientes (1 s, 2 s, 4 s... hasta 15 s). Si aun así no se puede, el mensaje se aparta al dead
     * letter ({@code <topic>.DLT}, con la causa en las cabeceras) y se sigue con los demás: el trabajo lo acabará
     * marcando FAILED el vigilante de trabajos atascados ({@link JobReaper}). Un mensaje ilegible
     * ({@link UnreadableMessageException}) no se reintenta: va directo al dead letter.
     */
    @Bean
    CommonErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka, MeterRegistry registry,
                                         @Value("${rutaflex.kafka.retry-max-elapsed:60s}") Duration retryMaxElapsed) {
        DeadLetterPublishingRecoverer deadLetter = new DeadLetterPublishingRecoverer(kafka,
                (record, error) -> new TopicPartition(Topics.deadLetterOf(record.topic()), -1));
        ConsumerRecordRecoverer recoverer = (record, error) -> {
            log.error("Message {} from {} moved to the dead letter topic: {}", record.key(), record.topic(),
                    error.getMessage());
            registry.counter("rutaflex.kafka.dead.lettered", "topic", record.topic()).increment();
            deadLetter.accept(record, error);
        };
        ExponentialBackOff backOff = new ExponentialBackOff(1000L, 2.0);
        backOff.setMaxInterval(15_000L);
        backOff.setMaxElapsedTime(retryMaxElapsed.toMillis());
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(UnreadableMessageException.class);
        return handler;
    }
}
