package com.rutaflex.api.job;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rutaflex.api.common.ConflictException;
import com.rutaflex.api.common.NotFoundException;
import com.rutaflex.api.common.ServiceUnavailableException;
import com.rutaflex.api.common.UnprocessableException;
import com.rutaflex.api.stop.StopResponse;
import com.rutaflex.api.stop.StopService;
import com.rutaflex.api.vehicle.VehicleResponse;
import com.rutaflex.api.vehicle.VehicleService;
import com.rutaflex.api.warehouse.WarehouseResponse;
import com.rutaflex.api.warehouse.WarehouseService;
import com.rutaflex.events.OptimizationCompleted;
import com.rutaflex.events.OptimizationCompleted.VehicleRoute;
import com.rutaflex.events.OptimizationRequested;
import com.rutaflex.events.OptimizationRequested.GeoPoint;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * Pide optimizaciones y refleja su avance. Pedir es asíncrono: se guarda el trabajo (QUEUED), se publica el
 * problema en Kafka y se responde sin esperar al cálculo. El resultado vuelve por Kafka y lo aplican los
 * métodos {@code on*}, que son idempotentes: Kafka entrega al menos una vez, así que el mismo mensaje puede
 * llegar repetido, y un mensaje tardío no debe deshacer un estado final.
 *
 * <p>Limitación conocida: el trabajo se guarda y el mensaje se publica en dos pasos. Si el proceso muere entre
 * ambos, el trabajo se queda en QUEUED sin mensaje. El patrón outbox lo resuelve y es la mejora prevista.
 */
@Service
public class OptimizationJobService {

    private static final Logger log = LoggerFactory.getLogger(OptimizationJobService.class);
    private static final int MAX_REASON_LENGTH = 1000;

    /** Lo que se guarda en la columna {@code result}. */
    record StoredResult(List<VehicleRoute> routes, long computeMillis) {
    }

    private final OptimizationJobRepository jobs;
    private final WarehouseService warehouses;
    private final VehicleService vehicles;
    private final StopService stops;
    private final OptimizationRequestPublisher publisher;
    private final ObjectMapper json;
    private final JobMetrics metrics;

    OptimizationJobService(OptimizationJobRepository jobs, WarehouseService warehouses, VehicleService vehicles,
                           StopService stops, OptimizationRequestPublisher publisher, ObjectMapper json,
                           JobMetrics metrics) {
        this.jobs = jobs;
        this.warehouses = warehouses;
        this.vehicles = vehicles;
        this.stops = stops;
        this.publisher = publisher;
        this.json = json;
        this.metrics = metrics;
    }

    public JobResponse request(LocalDate deliveryDate, UUID warehouseId) {
        WarehouseResponse warehouse = resolveWarehouse(warehouseId);
        List<VehicleResponse> fleet = vehicles.listByWarehouse(warehouse.id());
        if (fleet.isEmpty()) {
            throw new UnprocessableException("The warehouse has no vehicles to plan with");
        }
        List<StopResponse> dayStops = stops.listByDate(deliveryDate);
        if (dayStops.isEmpty()) {
            throw new UnprocessableException("There are no stops for " + deliveryDate);
        }

        UUID id;
        try {
            id = jobs.insert(warehouse.id(), deliveryDate);
        } catch (DuplicateKeyException e) {
            throw new ConflictException("An optimization for this warehouse and day is already in progress");
        }
        metrics.requested();

        try {
            publisher.publish(problem(id, deliveryDate, warehouse, fleet, dayStops));
        } catch (RuntimeException e) {
            // El trabajo no esta realmente en cola: se deja constancia y se avisa, en vez de dejarlo colgado.
            // Si ni siquiera eso se puede guardar, el 503 se da igual y el vigilante lo cerrara despues.
            try {
                if (jobs.markFailed(id, "The job could not be queued: the message could not be delivered to Kafka")) {
                    metrics.failed();
                }
            } catch (RuntimeException markFailure) {
                log.error("Job {}: could not mark it FAILED after a publish failure; the reaper will", id, markFailure);
            }
            throw new ServiceUnavailableException("The optimization could not be queued, try again shortly", e);
        }
        return accepted(id, warehouse.id(), deliveryDate);
    }

    /**
     * Respuesta al pedir: lo que se acaba de guardar. Si la lectura falla justo despues de publicar, el
     * trabajo ya esta en marcha, asi que se devuelve el estado inicial en vez de un error que invitaria a repetirlo.
     */
    private JobResponse accepted(UUID id, UUID warehouseId, LocalDate deliveryDate) {
        try {
            return get(id);
        } catch (RuntimeException e) {
            log.warn("Job {}: accepted, but reading it back failed; answering with its initial state", id, e);
            return new JobResponse(id, warehouseId, deliveryDate, JobStatus.QUEUED, null, null, null,
                    java.time.Instant.now(), null, null, null, null);
        }
    }

    public JobResponse get(UUID id) {
        return jobs.find(id).map(row -> toResponse(row, true)).orElseThrow(() -> new NotFoundException("Job", id));
    }

    public List<JobResponse> recent(LocalDate date, int limit) {
        return jobs.recent(date, limit).stream().map(row -> toResponse(row, false)).toList();
    }

    /**
     * La ruta de una furgoneta en el último plan completado de su almacén (o del día indicado). Vacío si todavía no
     * hay plan, o si en ese plan la furgoneta no sale. Solo se mira el plan más reciente: no se va a buscar uno
     * antiguo en el que la furgoneta sí saliera, porque no representaría el reparto actual.
     */
    public Optional<DriverRoute> driverRoute(UUID vehicleId, LocalDate date) {
        VehicleResponse vehicle = vehicles.get(vehicleId);
        WarehouseResponse warehouse = warehouses.get(vehicle.warehouseId());
        List<OptimizationJobRepository.Row> latest = jobs.recentCompleted(vehicle.warehouseId(), date, 1);
        if (latest.isEmpty() || latest.get(0).result() == null) {
            return Optional.empty();
        }
        OptimizationJobRepository.Row row = latest.get(0);
        VehicleRoute route = stored(row).routes().stream()
                .filter(candidate -> candidate.vehicleId().equals(vehicleId)).findFirst().orElse(null);
        if (route == null) {
            return Optional.empty();
        }

        Map<UUID, StopResponse> byId = stops.listByDate(row.deliveryDate()).stream()
                .collect(Collectors.toMap(StopResponse::id, Function.identity()));
        List<DriverRoute.Stop> resolved = route.stops().stream()
                .filter(planned -> byId.containsKey(planned.stopId()))
                .map(planned -> {
                    StopResponse stop = byId.get(planned.stopId());
                    return new DriverRoute.Stop(planned.sequence(), stop.id(), stop.address(), stop.location(),
                            stop.parcels(), stop.windowStart(), stop.windowEnd(), planned.estimatedArrival());
                }).toList();
        // Cambiaron los datos del día después de calcular: faltan paradas o hay paradas nuevas sin asignar.
        int plannedAcrossVehicles = stored(row).routes().stream().mapToInt(r -> r.stops().size()).sum();
        boolean outdated = resolved.size() != route.stops().size() || byId.size() != plannedAcrossVehicles;

        return Optional.of(new DriverRoute(row.id(), row.deliveryDate(), row.finishedAt().toInstant(),
                new DriverRoute.Vehicle(vehicle.id(), vehicle.name(), vehicle.capacityParcels(), vehicle.shiftStart(),
                        vehicle.shiftEnd()),
                new DriverRoute.Depot(warehouse.name(), warehouse.address(), warehouse.location()),
                route.distanceKm(), resolved.stream().mapToInt(DriverRoute.Stop::parcels).sum(), outdated, resolved));
    }

    private StoredResult stored(OptimizationJobRepository.Row row) {
        try {
            return json.readValue(row.result(), StoredResult.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The stored result of job " + row.id() + " is unreadable", e);
        }
    }

    // ---- resultados que llegan por Kafka (idempotentes) ----

    public void onStarted(UUID jobId) {
        record(jobId, "started", jobs.markRunning(jobId));
    }

    public void onCompleted(OptimizationCompleted event) {
        String result;
        try {
            result = json.writeValueAsString(new StoredResult(event.routes(), event.computeMillis()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise the optimization result", e);
        }
        boolean applied = jobs.markCompleted(event.jobId(), result, BigDecimal.valueOf(event.totalKm()),
                BigDecimal.valueOf(event.baselineKm()));
        record(event.jobId(), "completed", applied);
        if (applied) {
            metrics.completed(event);
        }
    }

    public void onFailed(UUID jobId, String reason) {
        String text = reason == null || reason.isBlank() ? "The optimization failed" : reason;
        if (text.length() > MAX_REASON_LENGTH) {
            text = text.substring(0, MAX_REASON_LENGTH);
        }
        boolean applied = jobs.markFailed(jobId, text);
        record(jobId, "failed", applied);
        if (applied) {
            metrics.failed();
        }
    }

    private static void record(UUID jobId, String event, boolean applied) {
        if (applied) {
            log.info("Job {}: {} applied", jobId, event);
        } else {
            log.info("Job {}: {} ignored (duplicate, late or unknown job)", jobId, event);
        }
    }

    // ---- ayudas ----

    private WarehouseResponse resolveWarehouse(UUID warehouseId) {
        if (warehouseId != null) {
            return warehouses.get(warehouseId);
        }
        List<WarehouseResponse> all = warehouses.list();
        if (all.isEmpty()) {
            throw new UnprocessableException("There is no warehouse yet");
        }
        if (all.size() > 1) {
            throw new UnprocessableException("warehouseId is required when there is more than one warehouse");
        }
        return all.get(0);
    }

    private static OptimizationRequested problem(UUID jobId, LocalDate date, WarehouseResponse warehouse,
                                                 List<VehicleResponse> fleet, List<StopResponse> dayStops) {
        return new OptimizationRequested(
                jobId,
                date,
                new OptimizationRequested.Warehouse(warehouse.id(), warehouse.name(),
                        new GeoPoint(warehouse.location().lat(), warehouse.location().lon())),
                fleet.stream()
                        .map(v -> new OptimizationRequested.Vehicle(v.id(), v.name(), v.capacityParcels(),
                                v.shiftStart(), v.shiftEnd()))
                        .toList(),
                dayStops.stream()
                        .map(s -> new OptimizationRequested.Stop(s.id(), s.address(),
                                new GeoPoint(s.location().lat(), s.location().lon()), s.parcels(),
                                s.windowStart(), s.windowEnd()))
                        .toList());
    }

    private JobResponse toResponse(OptimizationJobRepository.Row row, boolean withRoutes) {
        Long computeMillis = null;
        List<VehicleRoute> routes = null;
        if (withRoutes && row.result() != null) {
            try {
                StoredResult stored = json.readValue(row.result(), StoredResult.class);
                computeMillis = stored.computeMillis();
                routes = stored.routes();
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("The stored result of job " + row.id() + " is unreadable", e);
            }
        }
        return new JobResponse(row.id(), row.warehouseId(), row.deliveryDate(), row.status(), row.failureReason(),
                row.totalKm(), row.baselineKm(), row.requestedAt().toInstant(),
                row.startedAt() == null ? null : row.startedAt().toInstant(),
                row.finishedAt() == null ? null : row.finishedAt().toInstant(), computeMillis, routes);
    }
}
