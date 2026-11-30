package com.rutaflex.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rutaflex.api.AbstractApiTest;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.context.TestPropertySource;

/**
 * Las primeras cuentas. Como la base de datos se vacía antes de cada test, el arranque se invoca a mano
 * (tal y como lo haría Spring al iniciar la aplicación).
 */
class AccountBootstrapTest {

    private static AuthProperties properties(String secret, boolean demo) {
        return new AuthProperties(secret, Duration.ofHours(8), demo, null, 5, Duration.ofMinutes(1));
    }

    // ---- la clave de los tokens ----

    @Test
    void aSecretShorterThan32BytesIsRefusedAtStartup() {
        assertThatThrownBy(() -> new SecurityConfig().jwtKey(properties("too-short", false)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("at least 32 bytes");
    }

    @Test
    void aLongEnoughSecretIsUsedAsIs() {
        var key = new SecurityConfig().jwtKey(properties("0123456789abcdef0123456789abcdef", false));

        assertThat(key.getEncoded()).hasSize(32).isEqualTo("0123456789abcdef0123456789abcdef".getBytes());
    }

    @Test
    void withoutASecretARandomOneIsGeneratedAndDiffersEachTime() {
        var first = new SecurityConfig().jwtKey(properties("", false));
        var second = new SecurityConfig().jwtKey(properties(null, false));

        assertThat(first.getEncoded()).hasSize(32).isNotEqualTo(second.getEncoded());
    }

    // ---- primer coordinador ----

    @TestPropertySource(properties = {"rutaflex.security.bootstrap.username=Jefe",
            "rutaflex.security.bootstrap.password=clave-inicial-1"})
    @WithAnonymousUser
    @Nested
    class FirstCoordinator extends AbstractApiTest {

        @Autowired
        AccountBootstrap bootstrap;

        @Test
        void createsTheFirstCoordinatorWhenThereAreNoUsersAndTheyCanLogIn() throws Exception {
            bootstrap.run(null);

            assertThat(userService.count()).isEqualTo(1);
            assertThat(userService.list().get(0).username()).isEqualTo("jefe");
            assertThat(userService.list().get(0).role()).isEqualTo(Role.COORDINADOR);
            assertThat(login("Jefe", "clave-inicial-1")).isNotBlank();
        }

        @Test
        void runningItAgainChangesNothing() {
            bootstrap.run(null);
            bootstrap.run(null);

            assertThat(userService.count()).isEqualTo(1);
        }

        @Test
        void itNeverCreatesAnAccountWhenUsersAlreadyExist() {
            userService.create("ana", "password-123", Role.COORDINADOR, null);

            bootstrap.run(null);

            assertThat(userService.list()).extracting(AppUser::username).containsExactly("ana");
        }
    }

    // ---- usuarios de demostración ----

    @TestPropertySource(properties = "rutaflex.security.demo-users=true")
    @WithAnonymousUser
    @Nested
    class DemoUsers extends AbstractApiTest {

        @Autowired
        AccountBootstrap bootstrap;

        private List<UUID> vans() {
            UUID warehouse = UUID.randomUUID();
            jdbc.update("INSERT INTO warehouse (id, name, address, location) VALUES (?, 'W', 'A', "
                    + "ST_SetSRID(ST_MakePoint(-3.65, 40.19), 4326)::geography)", warehouse);
            return List.of("Furgoneta 1", "Furgoneta 2", "Furgoneta 3", "Furgoneta 4").stream().map(name -> {
                UUID id = UUID.randomUUID();
                jdbc.update("INSERT INTO vehicle (id, warehouse_id, name, capacity_parcels, shift_start, shift_end) "
                        + "VALUES (?, ?, ?, 60, '08:00', '15:00')", id, warehouse, name);
                return id;
            }).toList();
        }

        @Test
        void createsACoordinatorAndOneDriverPerVanLinkedToIt() throws Exception {
            List<UUID> vans = vans();

            bootstrap.run(null);

            assertThat(userService.list()).hasSize(5);
            assertThat(userService.list()).filteredOn(u -> u.role() == Role.COORDINADOR)
                    .extracting(AppUser::username).containsExactly("coordinador");
            for (int i = 1; i <= 4; i++) {
                String username = "repartidor" + i;
                AppUser driver = userService.list().stream().filter(u -> u.username().equals(username)).findFirst()
                        .orElseThrow();
                assertThat(driver.role()).isEqualTo(Role.REPARTIDOR);
                assertThat(driver.vehicleId()).isEqualTo(vans.get(i - 1));
            }
            assertThat(login("coordinador", AccountBootstrap.DEMO_PASSWORD)).isNotBlank();
            assertThat(login("repartidor3", AccountBootstrap.DEMO_PASSWORD)).isNotBlank();
        }

        @Test
        void itCreatesOnlyWhatIsMissingAndIsIdempotent() {
            vans();
            userService.create("coordinador", "mi-propia-clave", Role.COORDINADOR, null);

            bootstrap.run(null);
            bootstrap.run(null);

            assertThat(userService.count()).isEqualTo(5);
            // La cuenta que ya existía conserva su contraseña: no se pisa con la pública.
            assertThat(userService.authenticate("coordinador", "mi-propia-clave")).isPresent();
            assertThat(userService.authenticate("coordinador", AccountBootstrap.DEMO_PASSWORD)).isEmpty();
        }

        @Test
        void withoutTheSampleVansOnlyTheCoordinatorIsCreated() {
            bootstrap.run(null);

            assertThat(userService.list()).extracting(AppUser::username).containsExactly("coordinador");
        }

        @Test
        void theLoginPageIsToldThatThereIsADemo() throws Exception {
            mvc.perform(get("/api/auth/config")).andExpect(status().isOk()).andExpect(jsonPath("$.demo").value(true));
        }
    }
}
