package com.rutaflex.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** El bloqueo temporal tras varios fallos, con un reloj que se mueve a mano (sin esperar de verdad). */
class LoginThrottleTest {

    /** Un reloj que solo avanza cuando se le dice. */
    static class MovableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-12-14T08:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MovableClock clock = new MovableClock();
    private final LoginThrottle throttle = new LoginThrottle(clock,
            new AuthProperties(null, null, false, null, 3, Duration.ofMinutes(1)));

    @Test
    void itLetsTheAllowedNumberOfAttemptsThroughAndBlocksTheNext() {
        assertThat(throttle.acquire("1.1.1.1", "ana")).isZero();
        assertThat(throttle.acquire("1.1.1.1", "ana")).isZero();
        assertThat(throttle.acquire("1.1.1.1", "ana")).isZero();

        assertThat(throttle.acquire("1.1.1.1", "ana")).isPositive();
    }

    @Test
    void aBurstOfParallelAttemptsCannotSlipPastTheLimit() throws Exception {
        int threads = 60;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Long>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return throttle.acquire("6.6.6.6", "victima");
                }));
            }
            go.countDown();

            long allowed = 0;
            for (Future<Long> result : results) {
                if (result.get() == 0) {
                    allowed++;
                }
            }

            // Solo los 3 primeros llegan a comprobarse; los otros 57 se rechazan sin verificar contraseña.
            assertThat(allowed).isEqualTo(3);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theBlockIsLiftedWhenTheOldestAttemptLeavesTheWindow() {
        throttle.acquire("a", "ana");
        clock.advance(Duration.ofSeconds(20));
        throttle.acquire("a", "ana");
        throttle.acquire("a", "ana");
        long wait = throttle.acquire("a", "ana");
        assertThat(wait).isBetween(30L, 41L);

        clock.advance(Duration.ofSeconds(41)); // el primero ya tiene más de un minuto

        assertThat(throttle.acquire("a", "ana")).isZero();
    }

    @Test
    void originsAndUsersAreIndependent() {
        for (int i = 0; i < 3; i++) {
            throttle.acquire("atacante", "ana");
        }

        assertThat(throttle.acquire("atacante", "ana")).isPositive();
        // El usuario real, desde su propio origen, no se ve afectado.
        assertThat(throttle.acquire("casa-de-ana", "ana")).isZero();
        // Y el atacante sí puede probar otra cuenta (hasta el límite de su origen).
        assertThat(throttle.acquire("atacante", "luis")).isZero();
    }

    @Test
    void oneOriginTryingManyAccountsIsStoppedByTheOriginLimit() {
        int allowed = 0;
        for (int i = 0; i < 40; i++) {
            if (throttle.acquire("rociador", "usuario" + i) == 0) {
                allowed++;
            }
        }

        // 3 por cuenta, pero el origen en conjunto solo puede 4 × 3 = 12 intentos por ventana.
        assertThat(allowed).isEqualTo(12);
        assertThat(throttle.acquire("otro-origen", "usuario0")).isZero();
    }

    @Test
    void anAttemptBlockedForTheAccountDoesNotUseUpTheOriginsBudget() {
        for (int i = 0; i < 3; i++) {
            throttle.acquire("o", "ana");
        }
        for (int i = 0; i < 50; i++) {
            assertThat(throttle.acquire("o", "ana")).isPositive(); // bloqueado en la cuenta
        }

        // Ana está bloqueada, pero el origen solo gastó 3 de sus 12: otras cuentas siguen disponibles.
        assertThat(throttle.acquire("o", "luis")).isZero();
        assertThat(throttle.acquire("o", "rosa")).isZero();
    }

    @Test
    void aSuccessfulLoginClearsTheAccountsFailuresAndDoesNotCountForTheOrigin() {
        throttle.acquire("a", "ana");
        throttle.acquire("a", "ana");
        throttle.succeeded("a", "ana");

        assertThat(throttle.acquire("a", "ana")).isZero();
        assertThat(throttle.acquire("a", "ana")).isZero();
        assertThat(throttle.acquire("a", "ana")).isZero();
        assertThat(throttle.acquire("a", "ana")).isPositive();
    }

    @Test
    void attemptsOlderThanTheWindowDoNotCount() {
        throttle.acquire("a", "ana");
        throttle.acquire("a", "ana");
        clock.advance(Duration.ofMinutes(2));

        assertThat(throttle.acquire("a", "ana")).isZero();
        assertThat(throttle.acquire("a", "ana")).isZero();
        assertThat(throttle.acquire("a", "ana")).isZero();
    }

    @Test
    void expiredKeysAreCleanedUpSoMemoryDoesNotGrowWithoutBound() {
        for (int i = 0; i < 10_050; i++) {
            throttle.acquire("origen-" + i, "usuario");
        }
        assertThat(throttle.trackedKeys()).isGreaterThan(10_000);

        clock.advance(Duration.ofMinutes(2)); // todo ha caducado
        throttle.acquire("nuevo", "usuario"); // dispara la limpieza

        assertThat(throttle.trackedKeys()).isLessThanOrEqualTo(3);
    }
}
