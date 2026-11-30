package com.rutaflex.api.auth;

import com.rutaflex.api.common.ConflictException;
import com.rutaflex.api.common.NotFoundException;
import com.rutaflex.api.common.UnprocessableException;
import com.rutaflex.api.vehicle.VehicleService;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository users;
    private final VehicleService vehicles;
    private final PasswordEncoder encoder;
    /** Hash de una contraseña inexistente: se compara igual cuando el usuario no existe, para que tarde lo mismo. */
    private final String dummyHash;

    UserService(UserRepository users, VehicleService vehicles, PasswordEncoder encoder) {
        this.users = users;
        this.vehicles = vehicles;
        this.encoder = encoder;
        this.dummyHash = encoder.encode("not-a-real-password-" + UUID.randomUUID());
    }

    public AppUser create(String username, String rawPassword, Role role, UUID vehicleId) {
        if (role == Role.COORDINADOR && vehicleId != null) {
            throw new UnprocessableException("A coordinator has no vehicle");
        }
        if (vehicleId != null) {
            vehicles.get(vehicleId); // 404 si no existe
        }
        return users.insert(normalise(username), encoder.encode(rawPassword), role, vehicleId);
    }

    public List<AppUser> list() {
        return users.list();
    }

    public Optional<AppUser> find(UUID id) {
        return users.findById(id);
    }

    public long count() {
        return users.count();
    }

    public boolean exists(String username) {
        return users.findByUsername(normalise(username)).isPresent();
    }

    /**
     * El usuario si las credenciales son correctas. Tarda lo mismo exista o no el usuario (siempre se calcula un
     * hash), para que el tiempo de respuesta no delate qué usuarios hay.
     */
    public Optional<AppUser> authenticate(String username, String rawPassword) {
        Optional<UserRepository.Credentials> found = users.findByUsername(normalise(username));
        boolean matches = encoder.matches(rawPassword, found.map(UserRepository.Credentials::passwordHash)
                .orElse(dummyHash));
        return found.filter(credentials -> matches).map(UserRepository.Credentials::user);
    }

    /**
     * No se puede borrar el propio usuario ni al último coordinador: el sistema quedaría sin nadie que lo gestione.
     * La comprobación y el borrado van en una transacción con un bloqueo, porque si no dos coordinadores que se
     * borran mutuamente a la vez verían los dos «quedan 2» y se borrarían los dos.
     */
    @Transactional
    public void delete(UUID id, UUID requestedBy) {
        users.lockCoordinators();
        AppUser user = users.findById(id).orElseThrow(() -> new NotFoundException("User", id));
        if (id.equals(requestedBy)) {
            throw new ConflictException("You cannot delete your own account");
        }
        if (user.role() == Role.COORDINADOR && users.countByRole(Role.COORDINADOR) <= 1) {
            throw new ConflictException("You cannot delete the last coordinator");
        }
        users.delete(id);
    }

    static String normalise(String username) {
        return username.trim().toLowerCase(Locale.ROOT);
    }
}
