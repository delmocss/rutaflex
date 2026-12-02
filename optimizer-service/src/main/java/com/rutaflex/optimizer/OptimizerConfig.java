package com.rutaflex.optimizer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rutaflex.optimizer.solver.Assumptions;
import com.rutaflex.optimizer.solver.RouteSolver;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@EnableConfigurationProperties(OptimizerProperties.class)
class OptimizerConfig {

    /** Intentos totales antes de rendirse: el primero más los reintentos del back-off. */
    private static final int RETRIES = 2;

    @Bean
    RouteOptimizer routeOptimizer(OptimizerProperties properties) {
        return new RouteOptimizer(
                new RouteSolver(properties.spentLimit(), properties.unimprovedLimit(), properties.randomSeed()),
                Assumptions.DEFAULT);
    }

    @Bean
    OptimizationHandler optimizationHandler(RouteOptimizer optimizer, EventPublisher publisher,
                                            OptimizerProperties properties, MeterRegistry metrics) {
        return new OptimizationHandler(optimizer, publisher, properties.maxRequestAge(), metrics);
    }

    @Bean
    FailureReporter failureReporter(EventPublisher publisher, ObjectMapper json) {
        return new FailureReporter(publisher, json);
    }

    @Bean
    DeadLetters deadLetters(KafkaTemplate<String, String> kafka, MeterRegistry metrics) {
        return new KafkaDeadLetters(kafka, metrics);
    }

    /**
     * Reintenta los fallos inesperados (dos veces, con una pausa) y, si siguen fallando, avisa con
     * {@code optimization.failed} para que la API marque el trabajo como FALLIDO en vez de dejarlo esperando, y
     * aparta la petición al dead letter ({@code optimization.requested.DLT}). Ninguna de las dos acciones lanza
     * nunca (ver {@link FailureReporter} y {@link DeadLetters}), así que no pueden provocar reentregas en bucle.
     */
    @Bean
    CommonErrorHandler kafkaErrorHandler(FailureReporter failures, DeadLetters deadLetters) {
        return new DefaultErrorHandler((record, error) -> {
            Throwable cause = error.getCause() != null ? error.getCause() : error;
            // Solo el tipo de la excepcion: el mensaje puede contener detalles internos.
            String key = record.key() instanceof String k ? k : null;
            String value = record.value() instanceof String v ? v : null;
            String reason = "The optimizer could not process the request after " + (RETRIES + 1) + " attempts ("
                    + cause.getClass().getSimpleName() + ")";
            failures.report(key, value, reason, RETRIES + 1);
            deadLetters.send(record.topic(), key, value, reason);
        }, new FixedBackOff(2000L, RETRIES));
    }
}
