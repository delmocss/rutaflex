package com.rutaflex.api.job;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rutaflex.events.OptimizationCompleted;
import com.rutaflex.events.OptimizationFailed;
import com.rutaflex.events.OptimizationStarted;
import com.rutaflex.events.Topics;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Recibe el avance del optimizador. Un mensaje ilegible no se reintenta (nunca se volverá legible): va directo al
 * dead letter ({@code <topic>.DLT}, ver {@link KafkaConfig}). Un fallo transitorio al guardar (base de datos
 * caída) sí sube como excepción y Kafka reintenta; si sigue fallando, también acaba en el dead letter.
 */
@Component
class JobEventsListener {

    private final OptimizationJobService jobs;
    private final ObjectMapper json;

    JobEventsListener(OptimizationJobService jobs, ObjectMapper json) {
        this.jobs = jobs;
        this.json = json;
    }

    @KafkaListener(topics = Topics.OPTIMIZATION_STARTED)
    void onStarted(String payload) {
        jobs.onStarted(requireId(parse(payload, OptimizationStarted.class).jobId()));
    }

    @KafkaListener(topics = Topics.OPTIMIZATION_COMPLETED)
    void onCompleted(String payload) {
        OptimizationCompleted event = parse(payload, OptimizationCompleted.class);
        requireId(event.jobId());
        jobs.onCompleted(event);
    }

    @KafkaListener(topics = Topics.OPTIMIZATION_FAILED)
    void onFailed(String payload) {
        OptimizationFailed event = parse(payload, OptimizationFailed.class);
        jobs.onFailed(requireId(event.jobId()), event.reason());
    }

    private static java.util.UUID requireId(java.util.UUID jobId) {
        if (jobId == null) {
            throw new UnreadableMessageException("Message without a job id", null);
        }
        return jobId;
    }

    private <T> T parse(String payload, Class<T> type) {
        T event;
        try {
            event = json.readValue(payload, type);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new UnreadableMessageException("Unreadable " + type.getSimpleName() + " message: " + e.getMessage(), e);
        }
        if (event == null) {
            throw new UnreadableMessageException("Empty " + type.getSimpleName() + " message", null);
        }
        return event;
    }
}
