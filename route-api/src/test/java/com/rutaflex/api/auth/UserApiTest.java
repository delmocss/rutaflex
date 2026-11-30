package com.rutaflex.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.rutaflex.api.AbstractApiTest;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.web.servlet.ResultActions;

/** Gestión de usuarios con un coordinador real (token del login). */
@WithAnonymousUser
class UserApiTest extends AbstractApiTest {

    private String coordinator;

    @BeforeEach
    void coordinatorLogsIn() throws Exception {
        coordinator = tokenFor("ana", Role.COORDINADOR, null);
    }

    private ResultActions createUser(String json) throws Exception {
        return mvc.perform(post("/api/users").header("Authorization", "Bearer " + coordinator)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String user(String username, String password, String role, String vehicleId) {
        return "{\"username\": \"%s\", \"password\": \"%s\", \"role\": \"%s\", \"vehicleId\": %s}".formatted(
                username, password, role, vehicleId == null ? "null" : "\"" + vehicleId + "\"");
    }

    private UUID vehicle(String name) {
        UUID warehouse = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouse (id, name, address, location) VALUES (?, 'W', 'A', "
                + "ST_SetSRID(ST_MakePoint(-3.65, 40.19), 4326)::geography)", warehouse);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO vehicle (id, warehouse_id, name, capacity_parcels, shift_start, shift_end) "
                + "VALUES (?, ?, ?, 60, '08:00', '15:00')", id, warehouse, name);
        return id;
    }

    @Test
    void theCoordinatorCreatesADriverLinkedToAVehicleAndTheyCanLogIn() throws Exception {
        UUID van = vehicle("Furgoneta 1");

        createUser(user("rosa", "una-clave-larga", "REPARTIDOR", van.toString()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/users/")))
                .andExpect(jsonPath("$.username").value("rosa"))
                .andExpect(jsonPath("$.role").value("REPARTIDOR"))
                .andExpect(jsonPath("$.vehicleId").value(van.toString()))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        assertThat(login("rosa", "una-clave-larga")).isNotBlank();
    }

    @Test
    void thePasswordIsStoredHashedNeverInTheClear() throws Exception {
        createUser(user("rosa", "una-clave-larga", "COORDINADOR", null)).andExpect(status().isCreated());

        String stored = jdbc.queryForObject("SELECT password_hash FROM app_user WHERE username = 'rosa'", String.class);

        assertThat(stored).startsWith("$2").doesNotContain("una-clave-larga");
        assertThat(stored).hasSize(60);
    }

    @Test
    void theListNeverShowsPasswords() throws Exception {
        mvc.perform(get("/api/users").header("Authorization", "Bearer " + coordinator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].username").value("ana"))
                .andExpect(jsonPath("$[0].password").doesNotExist())
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist());
    }

    @Test
    void aDuplicateUsernameIsAConflictEvenWithDifferentCase() throws Exception {
        createUser(user("rosa", "una-clave-larga", "REPARTIDOR", null)).andExpect(status().isCreated());

        createUser(user("ROSA", "otra-clave-larga", "REPARTIDOR", null)).andExpect(status().isConflict());
        createUser(user("Ana", "otra-clave-larga", "REPARTIDOR", null)).andExpect(status().isConflict());
    }

    @Test
    void weakOrMalformedInputIsRejectedWithTheReason() throws Exception {
        createUser(user("rosa", "corta", "REPARTIDOR", null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.password").exists());
        createUser(user("ro", "una-clave-larga", "REPARTIDOR", null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.username").exists());
        createUser(user("rosa lopez", "una-clave-larga", "REPARTIDOR", null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.username").exists());
        createUser(user("rosa", "una-clave-larga", "ADMIN", null)).andExpect(status().isBadRequest());
        createUser("{\"username\": \"rosa\", \"password\": \"una-clave-larga\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.role").exists());
        assertThat(userService.count()).isEqualTo(1);
    }

    @Test
    void aPasswordOverBcryptsByteLimitIsRejectedInsteadOfBeingSilentlyTruncated() throws Exception {
        // 40 caracteres de 2 bytes = 80 bytes: dentro del límite de 72 caracteres pero no del de 72 bytes.
        String tooManyBytes = "é".repeat(40);

        createUser(user("rosa", tooManyBytes, "REPARTIDOR", null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.passwordWithinBcryptLimit").exists());
        createUser(user("rosa", "é".repeat(36), "REPARTIDOR", null)).andExpect(status().isCreated());
    }

    @Test
    void theVehicleMustExistAndOnlyDriversHaveOne() throws Exception {
        createUser(user("rosa", "una-clave-larga", "REPARTIDOR", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
        createUser(user("jefe", "una-clave-larga", "COORDINADOR", vehicle("Furgoneta 1").toString()))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void aVehicleHasAtMostOneDriver() throws Exception {
        UUID van = vehicle("Furgoneta 1");
        createUser(user("rosa", "una-clave-larga", "REPARTIDOR", van.toString())).andExpect(status().isCreated());

        createUser(user("pepe", "una-clave-larga", "REPARTIDOR", van.toString())).andExpect(status().isConflict());
    }

    @Test
    void deletingAUserRemovesTheirAccessAtOnce() throws Exception {
        String body = createUser(user("rosa", "una-clave-larga", "REPARTIDOR", null)).andReturn().getResponse()
                .getContentAsString();
        String id = JsonPath.read(body, "$.id");
        String rosa = login("rosa", "una-clave-larga");

        mvc.perform(delete("/api/users/" + id).header("Authorization", "Bearer " + coordinator))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + rosa)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/users/" + id).header("Authorization", "Bearer " + coordinator))
                .andExpect(status().isNotFound());
    }

    @Test
    void youCannotDeleteYourOwnAccount() throws Exception {
        String me = JsonPath.read(mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + coordinator))
                .andReturn().getResponse().getContentAsString(), "$.id");

        mvc.perform(delete("/api/users/" + me).header("Authorization", "Bearer " + coordinator))
                .andExpect(status().isConflict());
        assertThat(userService.count()).isEqualTo(1);
    }

    @Test
    void theLastCoordinatorCannotBeDeletedEvenBySomeoneElse() {
        AppUser last = userService.find(userService.list().get(0).id()).orElseThrow();

        // Aunque la petición la hiciera otra cuenta, el sistema no se queda sin coordinador.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> userService.delete(last.id(), UUID.randomUUID()))
                .isInstanceOf(com.rutaflex.api.common.ConflictException.class)
                .hasMessageContaining("last coordinator");
        assertThat(userService.count()).isEqualTo(1);
    }

    @Test
    void anotherCoordinatorCanBeDeletedWhileOneRemains() throws Exception {
        AppUser second = userService.create("luis", "password-123", Role.COORDINADOR, null);

        mvc.perform(delete("/api/users/" + second.id()).header("Authorization", "Bearer " + coordinator))
                .andExpect(status().isNoContent());
        assertThat(userService.count()).isEqualTo(1);
    }

    @Test
    void deletingAVehicleKeepsItsDriverButWithoutARoute() throws Exception {
        UUID van = vehicle("Furgoneta 1");
        createUser(user("rosa", "una-clave-larga", "REPARTIDOR", van.toString())).andExpect(status().isCreated());

        jdbc.update("DELETE FROM vehicle WHERE id = ?", van);

        mvc.perform(get("/api/users").header("Authorization", "Bearer " + coordinator))
                .andExpect(jsonPath("$[?(@.username=='rosa')].vehicleId").value(org.hamcrest.Matchers.contains((String) null)));
    }

    @Test
    void twoCoordinatorsDeletingEachOtherAtTheSameTimeNeverLeaveTheSystemWithoutOne() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 25; round++) {
                userService.list().stream().filter(u -> !u.username().equals("ana"))
                        .forEach(u -> userService.delete(u.id(), UUID.randomUUID()));
                AppUser ana = userService.list().stream().filter(u -> u.username().equals("ana")).findFirst()
                        .orElseThrow();
                AppUser luis = userService.create("luis", "password-123", Role.COORDINADOR, null);
                CountDownLatch go = new CountDownLatch(1);
                Callable<Boolean> anaDeletesLuis = () -> {
                    go.await();
                    return tryDelete(luis.id(), ana.id());
                };
                Callable<Boolean> luisDeletesAna = () -> {
                    go.await();
                    return tryDelete(ana.id(), luis.id());
                };
                Future<Boolean> first = pool.submit(anaDeletesLuis);
                Future<Boolean> second = pool.submit(luisDeletesAna);
                go.countDown();

                int deleted = (result(first) ? 1 : 0) + (result(second) ? 1 : 0);

                assertThat(deleted).as("round " + round + ": exactly one deletion succeeds").isEqualTo(1);
                assertThat(userService.list().stream().filter(u -> u.role() == Role.COORDINADOR).count())
                        .as("round " + round + ": one coordinator remains").isEqualTo(1);
                // Se restablece a "ana" para la siguiente ronda.
                if (userService.list().stream().noneMatch(u -> u.username().equals("ana"))) {
                    userService.create("ana", "password-123", Role.COORDINADOR, null);
                    userService.list().stream().filter(u -> u.username().equals("luis"))
                            .forEach(u -> userService.delete(u.id(), UUID.randomUUID()));
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private boolean tryDelete(UUID id, UUID requestedBy) {
        try {
            userService.delete(id, requestedBy);
            return true;
        } catch (com.rutaflex.api.common.ConflictException e) {
            return false;
        }
    }

    private static boolean result(Future<Boolean> future) throws InterruptedException, ExecutionException {
        return future.get();
    }
}
