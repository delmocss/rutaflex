package com.rutaflex.api;

import com.jayway.jsonpath.JsonPath;
import com.rutaflex.api.auth.LoginThrottle;
import com.rutaflex.api.auth.Role;
import com.rutaflex.api.auth.UserService;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base de los tests de integracion: PostgreSQL + PostGIS y Kafka reales (nunca H2 ni brokers simulados) y MockMvc.
 * Cada contenedor es unico para toda la ejecucion (patron singleton): arrancarlo una vez por
 * clase de test multiplicaria el tiempo por el numero de clases. La base se vacia antes de cada test.
 */
@SpringBootTest
@AutoConfigureMockMvc
// Por defecto las peticiones llevan un coordinador (la seguridad se prueba aparte, con tokens reales y
// @WithAnonymousUser): asi los tests de datos y trabajos no tienen que repetir el login en cada llamada.
@WithMockUser(roles = "COORDINADOR")
public abstract class AbstractApiTest {

    static final PostgreSQLContainer<?> POSTGIS = new PostgreSQLContainer<>(
            DockerImageName.parse("postgis/postgis:16-3.5").asCompatibleSubstituteFor("postgres"));

    protected static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.9.1"));

    static {
        POSTGIS.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGIS::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGIS::getUsername);
        registry.add("spring.datasource.password", POSTGIS::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected UserService userService;

    @Autowired
    protected LoginThrottle loginThrottle;

    /** Crea un usuario y devuelve su token, obtenido por el endpoint de login real. */
    protected String tokenFor(String username, Role role, UUID vehicleId) throws Exception {
        userService.create(username, "password-123", role, vehicleId);
        return login(username, "password-123");
    }

    protected String login(String username, String password) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\": \"%s\", \"password\": \"%s\"}".formatted(username, password)))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    @BeforeEach
    void cleanDatabase() {
        // El limitador de intentos vive en memoria: lo que fallo un test no debe bloquear a los siguientes.
        loginThrottle.clear();
        truncate();
    }

    /**
     * Tambien al terminar: la base de datos es compartida por todas las clases, y lo que deja el ultimo test de una
     * clase no debe afectar al ARRANQUE del contexto de la siguiente (por ejemplo, el modo demo se niega a arrancar
     * si encuentra cuentas reales). El orden en que se ejecutan las clases cambia de una maquina a otra.
     */
    @AfterEach
    void leaveDatabaseEmpty() {
        truncate();
    }

    private void truncate() {
        jdbc.execute("TRUNCATE app_user, outbox_event, optimization_job, delivery_stop, vehicle, warehouse CASCADE");
    }

    /** Lee del topic (desde el principio) hasta tener {@code expected} mensajes; falla si no llegan en 30 s. */
    protected static java.util.List<org.apache.kafka.clients.consumer.ConsumerRecord<String, String>> readDeadLetters(
            String topic, int expected) {
        return readUntil(topic, found -> found.size() >= expected, "Expected " + expected + " messages in " + topic);
    }

    /** El mensaje con esa clave en el topic (desde el principio); falla si no aparece en 30 s. */
    protected static org.apache.kafka.clients.consumer.ConsumerRecord<String, String> awaitMessageWithKey(
            String topic, String key) {
        return readUntil(topic, found -> found.stream().anyMatch(r -> key.equals(r.key())),
                "Expected a message with key " + key + " in " + topic).stream()
                .filter(r -> key.equals(r.key())).findFirst().orElseThrow();
    }

    private static java.util.List<org.apache.kafka.clients.consumer.ConsumerRecord<String, String>> readUntil(
            String topic, java.util.function.Predicate<
                    java.util.List<org.apache.kafka.clients.consumer.ConsumerRecord<String, String>>> done,
            String failure) {
        var props = new java.util.Properties();
        props.put("bootstrap.servers", KAFKA.getBootstrapServers());
        props.put("group.id", "test-" + java.util.UUID.randomUUID());
        props.put("auto.offset.reset", "earliest");
        props.put("key.deserializer", "org.apache.kafka.common.serialization.StringDeserializer");
        props.put("value.deserializer", "org.apache.kafka.common.serialization.StringDeserializer");
        var found = new java.util.ArrayList<org.apache.kafka.clients.consumer.ConsumerRecord<String, String>>();
        try (var consumer = new org.apache.kafka.clients.consumer.KafkaConsumer<String, String>(props)) {
            consumer.subscribe(java.util.List.of(topic));
            long deadline = System.currentTimeMillis() + 30_000;
            while (!done.test(found) && System.currentTimeMillis() < deadline) {
                consumer.poll(java.time.Duration.ofMillis(500)).forEach(found::add);
            }
        }
        if (!done.test(found)) {
            throw new AssertionError(failure + " but found " + found.size() + " messages");
        }
        return found;
    }
}
