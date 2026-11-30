package com.rutaflex.api.auth;

import java.time.Instant;
import java.util.UUID;

/** Un usuario, sin su contraseña (que nunca sale de la capa de acceso a datos salvo para comprobarla). */
public record AppUser(UUID id, String username, Role role, UUID vehicleId, Instant createdAt) {
}
