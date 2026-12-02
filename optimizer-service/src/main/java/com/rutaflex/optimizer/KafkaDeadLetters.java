package com.rutaflex.optimizer;

import com.rutaflex.events.Topics;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;

class KafkaDeadLetters implements DeadLetters {

    private static final Logger log = LoggerFactory.getLogger(KafkaDeadLetters.class);
    private static final long CONFIRMATION_SECONDS = 5;

    private final KafkaTemplate<String, String> kafka;
    private final MeterRegistry registry;

    KafkaDeadLetters(KafkaTemplate<String, String> kafka, MeterRegistry registry) {
        this.kafka = kafka;
        this.registry = registry;
    }

    @Override
    public void send(String topic, String key, String value, String reason) {
        try {
            ProducerRecord<String, String> record = new ProducerRecord<>(Topics.deadLetterOf(topic), key, value);
            record.headers().add("x-failure-reason", reason.getBytes(StandardCharsets.UTF_8));
            kafka.send(record).get(CONFIRMATION_SECONDS, TimeUnit.SECONDS);
            registry.counter("rutaflex.kafka.dead.lettered", "topic", topic).increment();
            log.error("Message {} from {} moved to the dead letter topic: {}", key, topic, reason);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Interrupted while moving message {} from {} to the dead letter topic", key, topic);
        } catch (Exception e) {
            log.error("Could not move message {} from {} to the dead letter topic ({}): {}", key, topic, e.toString(), reason);
        }
    }
}
