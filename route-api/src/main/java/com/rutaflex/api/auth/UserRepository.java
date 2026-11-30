package com.rutaflex.api.auth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class UserRepository {

    /** Usuario y su hash, para comprobar la contraseña. */
    record Credentials(AppUser user, String passwordHash) {
    }

    private static final String COLUMNS = "id, username, password_hash, role, vehicle_id, created_at";

    private final JdbcClient jdbc;

    UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    AppUser insert(String username, String passwordHash, Role role, UUID vehicleId) {
        return jdbc.sql("""
                        INSERT INTO app_user (username, password_hash, role, vehicle_id)
                        VALUES (:username, :hash, :role, :vehicle)
                        RETURNING """ + " " + COLUMNS)
                .param("username", username)
                .param("hash", passwordHash)
                .param("role", role.name())
                .param("vehicle", vehicleId)
                .query((rs, row) -> map(rs).user())
                .single();
    }

    Optional<Credentials> findByUsername(String username) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM app_user WHERE username = :username")
                .param("username", username)
                .query((rs, row) -> map(rs))
                .optional();
    }

    Optional<AppUser> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM app_user WHERE id = :id")
                .param("id", id)
                .query((rs, row) -> map(rs).user())
                .optional();
    }

    List<AppUser> list() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM app_user ORDER BY role, username")
                .query((rs, row) -> map(rs).user())
                .list();
    }

    boolean delete(UUID id) {
        return jdbc.sql("DELETE FROM app_user WHERE id = :id").param("id", id).update() == 1;
    }

    long count() {
        return jdbc.sql("SELECT count(*) FROM app_user").query(Long.class).single();
    }

    /**
     * Bloqueo (hasta el fin de la transacción) para comprobar y borrar coordinadores sin que dos peticiones
     * simultáneas se salten la comprobación del último coordinador.
     */
    void lockCoordinators() {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('app_user.coordinators'))").query().singleRow();
    }

    /** Cuántos coordinadores hay (para no dejar el sistema sin ninguno). */
    long countByRole(Role role) {
        return jdbc.sql("SELECT count(*) FROM app_user WHERE role = :role").param("role", role.name())
                .query(Long.class).single();
    }

    private static Credentials map(ResultSet rs) throws SQLException {
        return new Credentials(new AppUser(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                Role.valueOf(rs.getString("role")),
                rs.getObject("vehicle_id", UUID.class),
                rs.getObject("created_at", OffsetDateTime.class).toInstant()),
                rs.getString("password_hash"));
    }
}
