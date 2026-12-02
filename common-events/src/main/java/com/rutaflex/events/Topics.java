package com.rutaflex.events;

/** Nombres de los topics de Kafka. Un solo sitio para que API y optimizador no se desincronicen. */
public final class Topics {

    /** La API pide una optimizacion: lleva el problema completo (almacen, furgonetas, paradas). */
    public static final String OPTIMIZATION_REQUESTED = "optimization.requested";

    /** El optimizador avisa de que ha empezado a calcular (el trabajo pasa a RUNNING). */
    public static final String OPTIMIZATION_STARTED = "optimization.started";

    /** El optimizador devuelve las rutas calculadas. */
    public static final String OPTIMIZATION_COMPLETED = "optimization.completed";

    /** El optimizador avisa de que no pudo atender una peticion: el trabajo queda FALLIDO (es un aviso, no el dead letter). */
    public static final String OPTIMIZATION_FAILED = "optimization.failed";

    /**
     * Dead letter de un topic: ahi acaba un mensaje que no se pudo procesar ni reintentando (o que es ilegible),
     * con la causa en sus cabeceras, para poder investigarlo o reenviarlo sin que bloquee a los demas.
     */
    public static String deadLetterOf(String topic) {
        return topic + ".DLT";
    }

    private Topics() {
    }
}
