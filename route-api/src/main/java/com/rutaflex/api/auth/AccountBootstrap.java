package com.rutaflex.api.auth;

import com.rutaflex.api.vehicle.VehicleResponse;
import jakarta.validation.Validator;
import com.rutaflex.api.vehicle.VehicleService;
import com.rutaflex.api.warehouse.WarehouseResponse;
import com.rutaflex.api.warehouse.WarehouseService;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Crea las primeras cuentas al arrancar. Va después de la carga de datos de ejemplo (para poder ligar los
 * repartidores de demostración a sus furgonetas).
 *
 * <ul>
 *   <li><b>Primer coordinador</b>: si hay usuario y contraseña en {@code rutaflex.security.bootstrap.*} y todavía no
 *       existe ningún usuario. Solo actúa con la tabla vacía: no pisa ni restablece cuentas existentes.</li>
 *   <li><b>Usuarios de demostración</b> ({@code rutaflex.security.demo-users=true}): un coordinador y un repartidor
 *       por furgoneta, con una contraseña <b>pública</b>. Es para enseñar el proyecto: no se debe activar donde
 *       haya datos reales. Crea solo los que faltan.</li>
 * </ul>
 */
@Component
@Order(20)
class AccountBootstrap implements ApplicationRunner {

    static final String DEMO_PASSWORD = "rutaflex-demo";
    static final String DEMO_COORDINATOR = "coordinador";

    private static final Logger log = LoggerFactory.getLogger(AccountBootstrap.class);

    private final AuthProperties properties;
    private final UserService users;
    private final WarehouseService warehouses;
    private final VehicleService vehicles;
    private final Validator validator;

    AccountBootstrap(AuthProperties properties, UserService users, WarehouseService warehouses,
                     VehicleService vehicles, Validator validator) {
        this.properties = properties;
        this.users = users;
        this.warehouses = warehouses;
        this.vehicles = vehicles;
        this.validator = validator;
    }

    @Override
    public void run(ApplicationArguments args) {
        AuthProperties.Bootstrap bootstrap = properties.bootstrap();
        boolean hasBootstrap = bootstrap.username() != null && !bootstrap.username().isBlank()
                && bootstrap.password() != null && !bootstrap.password().isBlank();

        if (hasBootstrap && users.count() == 0) {
            requireValid(bootstrap.username(), bootstrap.password());
            try {
                users.create(bootstrap.username(), bootstrap.password(), Role.COORDINADOR, null);
                log.info("Created the first coordinator '{}'", bootstrap.username().trim().toLowerCase());
            } catch (DuplicateKeyException e) {
                // Otra instancia arrancó a la vez y ya lo creó: no es un error.
                log.info("The first coordinator already exists (created by another instance)");
            }
        }
        if (properties.demoUsers()) {
            createDemoUsers();
        }
        if (users.count() == 0) {
            log.warn("There are no users, so nobody can log in. Set RUTAFLEX_BOOTSTRAP_USERNAME and "
                    + "RUTAFLEX_BOOTSTRAP_PASSWORD to create the first coordinator.");
        }
    }

    /** Las mismas reglas que al crear un usuario por la API (nombre, longitud y límite de 72 bytes de BCrypt). */
    private void requireValid(String username, String password) {
        var violations = validator.validate(new UserController.UserRequest(username, password, Role.COORDINADOR, null));
        if (!violations.isEmpty()) {
            throw new IllegalStateException("The bootstrap account is not valid: " + violations.stream()
                    .map(v -> v.getPropertyPath() + " " + v.getMessage()).sorted().collect(Collectors.joining(", ")));
        }
    }

    private void createDemoUsers() {
        // Las cuentas de demostración tienen contraseña pública: no se crean en una base de datos con cuentas reales.
        Set<String> demoNames = Set.of(DEMO_COORDINATOR, "repartidor1", "repartidor2", "repartidor3", "repartidor4");
        List<String> real = users.list().stream().map(AppUser::username).filter(name -> !demoNames.contains(name))
                .toList();
        if (!real.isEmpty()) {
            throw new IllegalStateException("RUTAFLEX_DEMO_USERS is enabled but the database already has real "
                    + "accounts " + real + ". Demo accounts have a public password and are only for empty demo "
                    + "databases: turn the flag off or remove those accounts.");
        }
        log.warn("Demo users are enabled: accounts with a PUBLIC password exist. Do not use this with real data.");
        if (!users.exists(DEMO_COORDINATOR)) {
            users.create(DEMO_COORDINATOR, DEMO_PASSWORD, Role.COORDINADOR, null);
        }
        // Un repartidor por cada furgoneta "Furgoneta N" de los datos de ejemplo.
        List<VehicleResponse> fleet = warehouses.list().stream().map(WarehouseResponse::id)
                .flatMap(id -> vehicles.listByWarehouse(id).stream()).toList();
        for (int number = 1; number <= 4; number++) {
            String username = "repartidor" + number;
            String vehicleName = "Furgoneta " + number;
            Optional<VehicleResponse> vehicle = fleet.stream().filter(v -> v.name().equals(vehicleName)).findFirst();
            if (!users.exists(username) && vehicle.isPresent()) {
                users.create(username, DEMO_PASSWORD, Role.REPARTIDOR, vehicle.get().id());
            }
        }
    }
}
