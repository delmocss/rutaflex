package com.rutaflex.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** El bloqueo temporal tras varios fallos, con un reloj que se mueve a mano (sin esperar de verdad). */
class LoginThrottleTest {

    /** Un reloj que solo avanza cuando se le dice. */
    static class MovableClock extends Clock {
        private Instant now = Instant.parse("2026-12-14T08:00:00Z");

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
    void itBlocksOnlyAfterTheAllowedNumberOfFailures() {
        throttle.failed("a");
        throttle.failed("a");
        assertThat(throttle.blockedFor("a")).isZero();

        throttle.failed("a");

        assertThat(throttle.blockedFor("a")).isPositive();
    }

    @Test
    void theBlockIsLiftedWhenTheOldestFailureLeavesTheWindow() {
        throttle.failed("a");
        clock.advance(Duration.ofSeconds(20));
        throttle.failed("a");
        throttle.failed("a");
        assertThat(throttle.blockedFor("a")).isBetween(30L, 41L);

        clock.advance(Duration.ofSeconds(41)); // la primera falla ya tiene más de un minuto

        assertThat(throttle.blockedFor("a")).isZero();
    }

    @Test
    void keysAreIndependent() {
        for (int i = 0; i < 3; i++) {
            throttle.failed("attacker|ana");
        }

        assertThat(throttle.blockedFor("attacker|ana")).isPositive();
        assertThat(throttle.blockedFor("other|ana")).isZero();
        assertThat(throttle.blockedFor("attacker|luis")).isZero();
    }

    @Test
    void aSuccessClearsTheCount() {
        throttle.failed("a");
        throttle.failed("a");
        throttle.succeeded("a");
        throttle.failed("a");
        throttle.failed("a");

        assertThat(throttle.blockedFor("a")).isZero();
    }

    @Test
    void failuresOlderThanTheWindowDoNotCount() {
        throttle.failed("a");
        throttle.failed("a");
        clock.advance(Duration.ofMinutes(2));
        throttle.failed("a");

        assertThat(throttle.blockedFor("a")).isZero();
    }

    @Test
    void anUnknownKeyIsNeverBlocked() {
        assertThat(throttle.blockedFor("never-seen")).isZero();
    }
}
