package com.rutaflex.optimizer;

/**
 * Aparta un mensaje que no se pudo procesar al dead letter de su topic ({@code <topic>.DLT}) para poder
 * investigarlo o reenviarlo. <b>Nunca lanza</b>: se usa desde el gestor de errores, donde una excepcion provocaria
 * reentregas en bucle. Si no se puede apartar, se registra y el aviso de fallo a la API sigue siendo lo que cierra el trabajo.
 */
interface DeadLetters {

    void send(String topic, String key, String value, String reason);
}
