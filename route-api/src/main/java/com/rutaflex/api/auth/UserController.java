package com.rutaflex.api.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Gestión de usuarios: solo el COORDINADOR (lo impone la configuración de seguridad). */
@RestController
class UserController {

    record UserRequest(
            @NotBlank @Size(min = 3, max = 50) @Pattern(regexp = "^[A-Za-z0-9._-]+$",
                    message = "may only contain letters, digits, dots, hyphens and underscores") String username,
            @NotBlank @Size(min = 8, max = 72) String password,
            @NotNull Role role,
            UUID vehicleId) {

        /** BCrypt solo usa los primeros 72 bytes: con caracteres de varios bytes, 72 caracteres pueden pasarse. */
        @AssertTrue(message = "must be at most 72 bytes")
        boolean isPasswordWithinBcryptLimit() {
            return password == null || password.getBytes(StandardCharsets.UTF_8).length <= 72;
        }
    }

    private final UserService users;

    UserController(UserService users) {
        this.users = users;
    }

    @GetMapping("/api/users")
    List<AuthController.UserResponse> list() {
        return users.list().stream().map(AuthController.UserResponse::of).toList();
    }

    @PostMapping("/api/users")
    ResponseEntity<AuthController.UserResponse> create(@Valid @RequestBody UserRequest request) {
        AppUser created = users.create(request.username(), request.password(), request.role(), request.vehicleId());
        return ResponseEntity.created(URI.create("/api/users/" + created.id()))
                .body(AuthController.UserResponse.of(created));
    }

    @DeleteMapping("/api/users/{id}")
    ResponseEntity<Void> delete(@PathVariable UUID id, JwtAuthenticationToken authentication) {
        users.delete(id, UUID.fromString(authentication.getToken().getSubject()));
        return ResponseEntity.noContent().build();
    }
}
