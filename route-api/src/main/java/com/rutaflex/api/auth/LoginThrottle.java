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
 * Frena los intentos de adivinar una contraseña con dos contadores, ambos en una ventana deslizante:
 * <ul>
 *   <li>por <b>origen + usuario</b>: {@code maxFailures} intentos (5 por defecto). Frena a quien prueba muchas
 *       contraseñas contra una cuenta.</li>
 *   <li>por <b>origen</b>: {@code 4 × maxFailures}. Frena a quien prueba una contraseña contra muchas cuentas, y
 *       acota cuántas claves distintas puede crear un solo origen.</li>
 * </ul>
 *
 * <p>Cada intento se <b>reserva antes de comprobar la contraseña</b> (de forma atómica por clave), así que una
 * ráfaga de intentos en paralelo no se cuela: solo los primeros {@code maxFailures} llegan a comprobarse. Un inicio
 * de sesión correcto devuelve la reserva y borra los fallos de esa cuenta.
 *
 * <p>Límites que hay que conocer:
 * <ul>
 *   <li>El «origen» es la dirección remota de la conexión. Detrás de un proxy es la del proxy, y entonces todos los
 *       usuarios comparten origen (y un atacante puede bloquear una cuenta para todos): hay que configurar
 *       {@code RUTAFLEX_FORWARD_HEADERS=native} para que Tomcat use la IP real de {@code X-Forwarded-For}, y solo la
 *       acepta de proxies de confianza ({@code server.tomcat.remoteip.internal-proxies}).</li>
 *   <li>Vive en memoria: con varias instancias cada una cuenta por su lado, y un reinicio lo borra. Es una defensa
 *       básica, no un sustituto de limitar en el proxy.</li>
 * </ul>
 */
@Component
public class LoginThrottle {

    private static final int ORIGIN_FACTOR = 4;
    private static final int CLEANUP_THRESHOLD = 10_000;

    private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int maxFailures;
    private final Duration window;

    LoginThrottle(Clock clock, AuthProperties properties) {
        this.clock = clock;
        this.maxFailures = properties.maxLoginFailures();
        this.window = properties.loginLockout();
    }

    /**
     * Reserva un intento de inicio de sesión.
     *
     * @return 0 si se puede intentar; si no, los segundos que faltan para poder reintentar
     */
    long acquire(String origin, String username) {
        if (attempts.size() > CLEANUP_THRESHOLD) {
            cleanup();
        }
        long wait = reserve(originKey(origin), maxFailures * ORIGIN_FACTOR);
        if (wait > 0) {
            return wait;
        }
        wait = reserve(userKey(origin, username), maxFailures);
        if (wait > 0) {
            // El intento no llega a hacerse: se devuelve la reserva del origen.
            unreserve(originKey(origin));
        }
        return wait;
    }

    /** El inicio de sesión fue correcto: no cuenta como intento fallido ni para la cuenta ni para el origen. */
    void succeeded(String origin, String username) {
        attempts.remove(userKey(origin, username));
        unreserve(originKey(origin));
    }

    /** Claves que se están siguiendo (para comprobar que la limpieza acota la memoria). */
    int trackedKeys() {
        return attempts.size();
    }

    /** Olvida todo. Para los tests: el estado vive en memoria y se comparte entre los de un mismo contexto. */
    public void clear() {
        attempts.clear();
    }

    private long reserve(String key, int limit) {
        long[] wait = {0};
        attempts.compute(key, (k, existing) -> {
            Deque<Instant> recent = existing == null ? new ArrayDeque<>() : existing;
            prune(recent);
            if (recent.size() >= limit) {
                Instant frees = recent.peekFirst().plus(window);
                wait[0] = Math.max(1, Duration.between(clock.instant(), frees).toSeconds() + 1);
            } else {
                recent.addLast(clock.instant());
            }
            return recent;
        });
        return wait[0];
    }

    private void unreserve(String key) {
        attempts.computeIfPresent(key, (k, recent) -> {
            recent.pollLast();
            return recent.isEmpty() ? null : recent;
        });
    }

    /** Quita las claves vacías o caducadas, una a una y de forma atómica por clave. */
    private void cleanup() {
        for (String key : attempts.keySet()) {
            attempts.computeIfPresent(key, (k, recent) -> {
                prune(recent);
                return recent.isEmpty() ? null : recent;
            });
        }
    }

    private void prune(Deque<Instant> recent) {
        Instant limit = clock.instant().minus(window);
        while (!recent.isEmpty() && recent.peekFirst().isBefore(limit)) {
            recent.removeFirst();
        }
    }

    private static String originKey(String origin) {
        return "o|" + origin;
    }

    private static String userKey(String origin, String username) {
        return "u|" + origin + "|" + username;
    }
}
