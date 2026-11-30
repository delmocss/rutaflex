package com.rutaflex.api.auth;

import com.rutaflex.api.common.NotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthController {

    record LoginRequest(@NotBlank @Size(max = 100) String username, @NotBlank @Size(max = 200) String password) {
    }

    record UserResponse(UUID id, String username, Role role, UUID vehicleId) {
        static UserResponse of(AppUser user) {
            return new UserResponse(user.id(), user.username(), user.role(), user.vehicleId());
        }
    }

    record LoginResponse(String accessToken, String tokenType, Instant expiresAt, UserResponse user) {
    }

    /** Lo que el cliente necesita saber antes de iniciar sesión. */
    record AuthConfig(boolean demo) {
    }

    private final UserService users;
    private final TokenService tokens;
    private final LoginThrottle throttle;
    private final AuthProperties properties;

    AuthController(UserService users, TokenService tokens, LoginThrottle throttle, AuthProperties properties) {
        this.users = users;
        this.tokens = tokens;
        this.throttle = throttle;
        this.properties = properties;
    }

    @PostMapping("/api/auth/login")
    LoginResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        String origin = http.getRemoteAddr();
        String username = UserService.normalise(request.username());
        // El intento se reserva ANTES de comprobar la contraseña: una ráfaga en paralelo no se cuela.
        long wait = throttle.acquire(origin, username);
        if (wait > 0) {
            throw new AuthExceptions.TooManyAttempts(wait);
        }
        AppUser user = users.authenticate(request.username(), request.password()).orElse(null);
        if (user == null) {
            throw new AuthExceptions.InvalidCredentials(); // el intento ya está contado
        }
        throttle.succeeded(origin, username);
        TokenService.IssuedToken token = tokens.issue(user);
        return new LoginResponse(token.value(), "Bearer", token.expiresAt(), UserResponse.of(user));
    }

    @GetMapping("/api/auth/me")
    UserResponse me(JwtAuthenticationToken authentication) {
        UUID id = UUID.fromString(authentication.getToken().getSubject());
        return users.find(id).map(UserResponse::of).orElseThrow(() -> new NotFoundException("User", id));
    }

    @GetMapping("/api/auth/config")
    AuthConfig config() {
        return new AuthConfig(properties.demoUsers());
    }
}
