package com.rutaflex.api.auth;

import java.util.List;
import java.util.UUID;
import org.springframework.core.convert.converter.Converter;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Del token a la autenticación. El rol sale de la base de datos, no del token: si el usuario se borra o cambia de
 * rol, el cambio vale en la siguiente petición. Un token de un usuario que ya no existe se rechaza (401).
 */
@Component
class UserAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final UserService users;

    UserAuthenticationConverter(UserService users) {
        this.users = users;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        UUID id;
        try {
            id = UUID.fromString(jwt.getSubject());
        } catch (RuntimeException e) {
            throw new BadCredentialsException("Invalid token subject");
        }
        AppUser user;
        try {
            user = users.find(id).orElseThrow(() -> new BadCredentialsException("Unknown user"));
        } catch (DataAccessException e) {
            // No es que el token sea malo: no se puede comprobar. Se distingue (503, no 401) para que el cliente
            // no cierre una sesión válida por un fallo pasajero de la base de datos.
            throw new AuthenticationUnavailableException("The user could not be looked up", e);
        }
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(user.role().authority())),
                user.username());
    }
}
