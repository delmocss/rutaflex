package com.rutaflex.api.auth;

import org.springframework.security.core.AuthenticationException;

/**
 * No se ha podido comprobar la autenticación (la base de datos no responde): ni el token es válido ni es inválido.
 * Es una excepción propia y no una {@code AuthenticationServiceException} porque Spring Security reenvía esas como
 * un error 500 sin pasar por el punto de entrada; así se puede responder 503.
 */
class AuthenticationUnavailableException extends AuthenticationException {

    AuthenticationUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
