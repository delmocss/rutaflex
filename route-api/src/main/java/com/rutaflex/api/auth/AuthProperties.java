package com.rutaflex.api.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuración de seguridad ({@code rutaflex.security.*}).
 *
 * @param jwtSecret      clave con la que se firman los tokens (HS256), al menos 32 caracteres. Si no se indica, se
 *                       genera una aleatoria al arrancar: sirve para desarrollo, pero los tokens dejan de valer en
 *                       cada reinicio y no funciona con varias instancias. En producción hay que definirla.
 * @param tokenTtl       validez de un token (una jornada de trabajo por defecto). No hay refresco: al caducar hay que
 *                       volver a entrar.
 * @param demoUsers      crea usuarios de demostración con contraseña pública (coordinador y un repartidor por
 *                       furgoneta de los datos de ejemplo) y lo anuncia en {@code /api/auth/config}. Solo para demos.
 * @param bootstrap      primer coordinador, que se crea al arrancar si todavía no hay ningún usuario
 * @param maxLoginFailures intentos fallidos seguidos permitidos antes de bloquear temporalmente (por usuario y origen)
 * @param loginLockout   cuánto dura ese bloqueo
 */
@ConfigurationProperties(prefix = "rutaflex.security")
public record AuthProperties(String jwtSecret, Duration tokenTtl, boolean demoUsers, Bootstrap bootstrap,
                             int maxLoginFailures, Duration loginLockout) {

    public record Bootstrap(String username, String password) {
    }

    public AuthProperties {
        if (tokenTtl == null || tokenTtl.isZero() || tokenTtl.isNegative()) {
            tokenTtl = Duration.ofHours(8);
        }
        if (bootstrap == null) {
            bootstrap = new Bootstrap(null, null);
        }
        if (maxLoginFailures <= 0) {
            maxLoginFailures = 5;
        }
        if (loginLockout == null || loginLockout.isZero() || loginLockout.isNegative()) {
            loginLockout = Duration.ofMinutes(1);
        }
    }
}
