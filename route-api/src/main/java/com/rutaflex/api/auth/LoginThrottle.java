package com.rutaflex.api.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Frena los intentos de adivinar una contraseña: tras {@code maxFailures} intentos fallidos dentro de la ventana
 * de bloqueo, el siguiente intento se rechaza sin ni siquiera comprobar la contraseña. La clave es usuario +
 * origen, para que alguien desde fuera no pueda dejar sin acceso a un usuario real desde cualquier sitio.
 *
 * <p>Vive en memoria: con varias instancias de la API cada una cuenta por su lado, y un reinicio lo borra. Es una
 * defensa básica, no un sustituto de limitar en el proxy.
 */
@Component
public class LoginThrottle {

    private static final int MAX_KEYS = 10_000;

    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int maxFailures;
    private final Duration window;

    LoginThrottle(Clock clock, AuthProperties properties) {
        this.clock = clock;
        this.maxFailures = properties.maxLoginFailures();
        this.window = properties.loginLockout();
    }

    /** Segundos que faltan para poder reintentar, o 0 si no está bloqueado. */
    long blockedFor(String key) {
        Deque<Instant> recent = failures.get(key);
        if (recent == null) {
            return 0;
        }
        synchronized (recent) {
            prune(recent);
            if (recent.size() < maxFailures) {
                return 0;
            }
            Instant frees = recent.peekFirst().plus(window);
            return Math.max(1, Duration.between(clock.instant(), frees).toSeconds() + 1);
        }
    }

    void failed(String key) {
        if (failures.size() > MAX_KEYS) {
            failures.values().removeIf(deque -> {
                synchronized (deque) {
                    prune(deque);
                    return deque.isEmpty();
                }
            });
        }
        Deque<Instant> recent = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (recent) {
            prune(recent);
            recent.addLast(clock.instant());
        }
    }

    /** Olvida todos los fallos. Para los tests: el estado vive en memoria y se comparte entre los de un mismo contexto. */
    public void clear() {
        failures.clear();
    }

    void succeeded(String key) {
        failures.remove(key);
    }

    private void prune(Deque<Instant> recent) {
        Instant limit = clock.instant().minus(window);
        while (!recent.isEmpty() && recent.peekFirst().isBefore(limit)) {
            recent.removeFirst();
        }
    }
}
