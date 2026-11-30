package com.rutaflex.api.job;

import com.rutaflex.api.common.GeoPoint;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * La ruta de una furgoneta tal como la ve su repartidor: el plan del día con las paradas ya resueltas
 * (dirección, bultos, franja y hora estimada).
 *
 * @param outdated alguna parada del plan ya no existe: se han cambiado los datos después de calcularlo y conviene
 *                 pedir al coordinador que vuelva a optimizar
 */
public record DriverRoute(
        UUID jobId,
        LocalDate deliveryDate,
        Instant calculatedAt,
        Vehicle vehicle,
        Depot depot,
        double distanceKm,
        int parcels,
        boolean outdated,
        List<Stop> stops) {

    public record Vehicle(UUID id, String name, int capacityParcels, LocalTime shiftStart, LocalTime shiftEnd) {
    }

    public record Depot(String name, String address, GeoPoint location) {
    }

    /** {@code estimatedArrival} es la hora estimada de inicio de la atención (si llega antes de la franja, espera). */
    public record Stop(int sequence, UUID id, String address, GeoPoint location, int parcels, LocalTime windowStart,
                       LocalTime windowEnd, LocalTime estimatedArrival) {
    }
}
