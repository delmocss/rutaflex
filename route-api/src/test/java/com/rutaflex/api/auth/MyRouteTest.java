package com.rutaflex.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rutaflex.api.AbstractApiTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.web.servlet.ResultActions;

/**
 * La ruta del repartidor: solo la de su furgoneta, resuelta con direcciones y horas. Los datos se insertan
 * directamente (un plan ya calculado) para comprobar la lectura sin depender del optimizador.
 */
@WithAnonymousUser
class MyRouteTest extends AbstractApiTest {

    private UUID warehouse;
    private UUID van1;
    private UUID van2;
    private UUID s1;
    private UUID s2;
    private UUID s3;
    private UUID s4;

    @BeforeEach
    void data() {
        warehouse = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouse (id, name, address, location) VALUES (?, 'Almacen Sur', 'Valdemoro', "
                + "ST_SetSRID(ST_MakePoint(-3.656, 40.1985), 4326)::geography)", warehouse);
        van1 = vehicle("Furgoneta 1");
        van2 = vehicle("Furgoneta 2");
        s1 = stop("Calle Uno", "2026-12-14", 2, "09:00", "11:00");
        s2 = stop("Calle Dos", "2026-12-14", 3, null, null);
        s3 = stop("Calle Tres", "2026-12-14", 1, null, null);
        s4 = stop("Calle Cuatro", "2026-12-14", 4, null, null);
    }

    private UUID vehicle(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO vehicle (id, warehouse_id, name, capacity_parcels, shift_start, shift_end) "
                + "VALUES (?, ?, ?, 60, '08:00', '15:00')", id, warehouse, name);
        return id;
    }

    private UUID stop(String address, String date, int parcels, String from, String to) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO delivery_stop (id, delivery_date, address, location, parcels, window_start, "
                + "window_end) VALUES (?, ?::date, ?, ST_SetSRID(ST_MakePoint(-3.7, 40.2), 4326)::geography, ?, "
                + "?::time, ?::time)", id, date, address, parcels, from, to);
        return id;
    }

    /** Un plan completado de ese día: cada ruta es (furgoneta, paradas en orden). */
    private void plan(String date, String finishedAt, Object... routes) {
        StringBuilder json = new StringBuilder("{\"computeMillis\": 1000, \"routes\": [");
        for (int i = 0; i < routes.length; i += 2) {
            UUID vehicle = (UUID) routes[i];
            UUID[] stops = (UUID[]) routes[i + 1];
            json.append(i > 0 ? "," : "").append("{\"vehicleId\": \"").append(vehicle).append("\", \"distanceKm\": 12.5, ")
                    .append("\"stops\": [");
            for (int s = 0; s < stops.length; s++) {
                json.append(s > 0 ? "," : "").append("{\"stopId\": \"").append(stops[s]).append("\", \"sequence\": ")
                        .append(s + 1).append(", \"estimatedArrival\": \"09:").append(10 + s * 10).append(":00\"}");
            }
            json.append("]}");
        }
        json.append("]}");
        jdbc.update("INSERT INTO optimization_job (warehouse_id, delivery_date, status, result, total_km, baseline_km, "
                + "requested_at, finished_at) VALUES (?, ?::date, 'COMPLETED', CAST(? AS jsonb), 25, 100, "
                + "?::timestamptz, ?::timestamptz)", warehouse, date, json.toString(), finishedAt, finishedAt);
    }

    private ResultActions route(String token, String query) throws Exception {
        return mvc.perform(get("/api/me/route" + query).header("Authorization", "Bearer " + token));
    }

    @Test
    void aDriverSeesTheirOwnRouteWithAddressesTimesAndWindows() throws Exception {
        plan("2026-12-14", "2026-12-14T10:00:00Z", van1, new UUID[] {s1, s3}, van2, new UUID[] {s2, s4});
        String rosa = tokenFor("rosa", Role.REPARTIDOR, van1);

        route(rosa, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveryDate").value("2026-12-14"))
                .andExpect(jsonPath("$.vehicle.name").value("Furgoneta 1"))
                .andExpect(jsonPath("$.vehicle.capacityParcels").value(60))
                .andExpect(jsonPath("$.depot.name").value("Almacen Sur"))
                .andExpect(jsonPath("$.distanceKm").value(12.5))
                .andExpect(jsonPath("$.parcels").value(3))
                .andExpect(jsonPath("$.outdated").value(false))
                .andExpect(jsonPath("$.stops", hasSize(2)))
                .andExpect(jsonPath("$.stops[*].address", contains("Calle Uno", "Calle Tres")))
                .andExpect(jsonPath("$.stops[*].sequence", contains(1, 2)))
                .andExpect(jsonPath("$.stops[0].estimatedArrival").value("09:10:00"))
                .andExpect(jsonPath("$.stops[0].windowStart").value("09:00:00"))
                .andExpect(jsonPath("$.stops[0].windowEnd").value("11:00:00"))
                .andExpect(jsonPath("$.stops[1].windowStart").doesNotExist());
    }

    @Test
    void aDriverNeverSeesAnotherVehiclesStops() throws Exception {
        plan("2026-12-14", "2026-12-14T10:00:00Z", van1, new UUID[] {s1, s3}, van2, new UUID[] {s2, s4});
        String rosa = tokenFor("rosa", Role.REPARTIDOR, van1);
        String pepe = tokenFor("pepe", Role.REPARTIDOR, van2);

        String rosasBody = route(rosa, "").andReturn().getResponse().getContentAsString();
        route(pepe, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicle.name").value("Furgoneta 2"))
                .andExpect(jsonPath("$.stops[*].address", contains("Calle Dos", "Calle Cuatro")));

        assertThat(rosasBody).doesNotContain("Calle Dos").doesNotContain("Calle Cuatro").doesNotContain("Furgoneta 2");
    }

    @Test
    void thereIsNoWayToAskForSomeoneElsesRoute() throws Exception {
        plan("2026-12-14", "2026-12-14T10:00:00Z", van1, new UUID[] {s1, s3}, van2, new UUID[] {s2, s4});
        String rosa = tokenFor("rosa", Role.REPARTIDOR, van1);

        // El endpoint no admite elegir furgoneta: ni por parámetro ni por ruta.
        route(rosa, "?vehicleId=" + van2).andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicle.name").value("Furgoneta 1"));
        mvc.perform(get("/api/me/route/" + van2).header("Authorization", "Bearer " + rosa))
                .andExpect(status().isNotFound());
    }

    @Test
    void withoutAnyPlanYetItIsNotFound() throws Exception {
        String rosa = tokenFor("rosa", Role.REPARTIDOR, van1);

        route(rosa, "").andExpect(status().isNotFound());
    }

    @Test
    void aDriverWithoutAVehicleGetsAClearConflict() throws Exception {
        plan("2026-12-14", "2026-12-14T10:00:00Z", van1, new UUID[] {s1}, van2, new UUID[] {s2});
        String sinFurgoneta = tokenFor("sin-furgoneta", Role.REPARTIDOR, null);

        route(sinFurgoneta, "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("No vehicle is assigned to your account"));
    }

    @Test
    void onlyTheLatestPlanCountsAndTheDateParameterPicksAnotherDay() throws Exception {
        UUID oldStop = stop("Calle Vieja", "2026-12-10", 1, null, null);
        plan("2026-12-10", "2026-12-10T10:00:00Z", van1, new UUID[] {oldStop});
        plan("2026-12-14", "2026-12-14T10:00:00Z", van1, new UUID[] {s1, s3}, van2, new UUID[] {s2, s4});
        // Un plan más reciente del mismo día, con otro orden: es el que cuenta.
        plan("2026-12-14", "2026-12-14T12:00:00Z", van1, new UUID[] {s3, s1}, van2, new UUID[] {s2, s4});
        String rosa = tokenFor("rosa", Role.REPARTIDOR, van1);

        route(rosa, "").andExpect(jsonPath("$.deliveryDate").value("2026-12-14"))
                .andExpect(jsonPath("$.stops[*].address", contains("Calle Tres", "Calle Uno")));
        route(rosa, "?date=2026-12-10").andExpect(jsonPath("$.stops[*].address", contains("Calle Vieja")));
        route(rosa, "?date=2026-12-01").andExpect(status().isNotFound());
        route(rosa, "?date=not-a-date").andExpect(status().isBadRequest());
    }

    @Test
    void ifTheVehicleDoesNotLeaveInTheLatestPlanThereIsNoRouteInsteadOfAnOldOne() throws Exception {
        plan("2026-12-14", "2026-12-14T10:00:00Z", van1, new UUID[] {s1, s3}, van2, new UUID[] {s2});
        plan("2026-12-14", "2026-12-14T12:00:00Z", van2, new UUID[] {s1, s2, s3, s4});
        String rosa = tokenFor("rosa", Role.REPARTIDOR, van1);

        route(rosa, "").andExpect(status().isNotFound());
    }

    @Test
    void ifTheDaysStopsChangeAfterPlanningTheRouteSaysItIsOutdated() throws Exception {
        plan("2026-12-14", "2026-12-14T10:00:00Z", van1, new UUID[] {s1, s3}, van2, new UUID[] {s2, s4});
        String rosa = tokenFor("rosa", Role.REPARTIDOR, van1);

        // Una parada nueva sin asignar.
        stop("Calle Nueva", "2026-12-14", 1, null, null);
        route(rosa, "").andExpect(jsonPath("$.outdated").value(true)).andExpect(jsonPath("$.stops", hasSize(2)));

        // Y una parada de mi ruta borrada: desaparece de la lista, no rompe nada.
        jdbc.update("DELETE FROM delivery_stop WHERE id = ?", s3);
        route(rosa, "").andExpect(jsonPath("$.outdated").value(true))
                .andExpect(jsonPath("$.stops[*].address", contains("Calle Uno")));
    }

    @Test
    void theRouteSurvivesTheDriversVehicleLosingItsAssignment() throws Exception {
        plan("2026-12-14", "2026-12-14T10:00:00Z", van1, new UUID[] {s1}, van2, new UUID[] {s2});
        String rosa = tokenFor("rosa", Role.REPARTIDOR, van1);
        jdbc.update("DELETE FROM vehicle WHERE id = ?", van1);

        // La furgoneta se borró: el repartidor sigue existiendo pero sin ruta asignada.
        route(rosa, "").andExpect(status().isConflict());
    }
}
