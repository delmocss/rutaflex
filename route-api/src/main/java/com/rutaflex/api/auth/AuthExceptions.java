package com.rutaflex.api.auth;

/** Contenedor de las excepciones de autenticación (se traducen a respuestas en el manejador de errores). */
public final class AuthExceptions {

    private AuthExceptions() {
    }

    /**
     * Usuario o contraseña incorrectos. Es la misma excepción (y el mismo mensaje) para un usuario que no existe y
     * para una contraseña equivocada: así la respuesta no permite averiguar qué usuarios hay.
     */
    public static class InvalidCredentials extends RuntimeException {
        public InvalidCredentials() {
            super("Invalid username or password");
        }
    }

    /** Demasiados intentos fallidos seguidos: se bloquea temporalmente. */
    public static class TooManyAttempts extends RuntimeException {
        private final long retryAfterSeconds;

        public TooManyAttempts(long retryAfterSeconds) {
            super("Too many failed attempts, try again later");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }
}
