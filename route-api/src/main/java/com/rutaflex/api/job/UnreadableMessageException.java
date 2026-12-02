package com.rutaflex.api.job;

/** Un mensaje de Kafka que no se puede interpretar: reintentarlo no lo arregla, asi que va directo al dead letter. */
class UnreadableMessageException extends RuntimeException {

    UnreadableMessageException(String message, Throwable cause) {
        super(message, cause);
    }
}
