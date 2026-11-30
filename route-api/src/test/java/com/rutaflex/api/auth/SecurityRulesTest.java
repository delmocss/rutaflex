package com.rutaflex.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.rutaflex.api.AbstractApiTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Quién puede hacer qué. Los tokens son reales (se obtienen con el login) o están fabricados a propósito para
 * comprobar que se rechazan: caducados, de otro emisor, firmados con otra clave, manipulados o sin firma.
 */
@WithAnonymousUser
class SecurityRulesTest extends AbstractApiTest {

    private static final String RANDOM_ID = UUID.randomUUID().toString();

    /** Operaciones de gestión: solo para el coordinador. */
    static Stream<Arguments> coordinatorOnly() {
        return Stream.of(
                Arguments.of(HttpMethod.GET, "/api/warehouses"),
                Arguments.of(HttpMethod.POST, "/api/warehouses"),
                Arguments.of(HttpMethod.GET, "/api/stops?date=2026-12-14"),
                Arguments.of(HttpMethod.POST, "/api/stops"),
                Arguments.of(HttpMethod.DELETE, "/api/stops/" + RANDOM_ID),
                Arguments.of(HttpMethod.POST, "/api/stops/import?date=2026-12-14"),
                Arguments.of(HttpMethod.GET, "/api/vehicles/" + RANDOM_ID),
                Arguments.of(HttpMethod.DELETE, "/api/vehicles/" + RANDOM_ID),
                Arguments.of(HttpMethod.POST, "/api/optimizations"),
                Arguments.of(HttpMethod.GET, "/api/optimizations"),
                Arguments.of(HttpMethod.GET, "/api/optimizations/" + RANDOM_ID),
                Arguments.of(HttpMethod.GET, "/api/users"),
                Arguments.of(HttpMethod.POST, "/api/users"),
                Arguments.of(HttpMethod.DELETE, "/api/users/" + RANDOM_ID),
                Arguments.of(HttpMethod.GET, "/actuator/metrics"),
                Arguments.of(HttpMethod.GET, "/actuator/metrics/rutaflex.jobs.requested"));
    }

    @Autowired
    JwtEncoder encoder;

    private ResultActions call(HttpMethod method, String path, String token) throws Exception {
        var builder = request(method, path).contentType(MediaType.APPLICATION_JSON).content("{}");
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(builder);
    }

    // ---- sin sesión ----

    @ParameterizedTest(name = "{0} {1} sin sesión -> 401")
    @MethodSource("coordinatorOnly")
    void anonymousCannotUseTheManagementEndpoints(HttpMethod method, String path) throws Exception {
        call(method, path, null)
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void anonymousCannotReachTheDriverOrAccountEndpointsEither() throws Exception {
        call(HttpMethod.GET, "/api/me/route", null).andExpect(status().isUnauthorized());
        call(HttpMethod.GET, "/api/auth/me", null).andExpect(status().isUnauthorized());
    }

    @Test
    void healthAndInfoAreOpenSoThatMonitoringWorks() throws Exception {
        call(HttpMethod.GET, "/actuator/health", null).andExpect(status().isOk());
        call(HttpMethod.GET, "/actuator/info", null).andExpect(status().isOk());
    }

    @Test
    void whatWasNotForeseenIsClosedNotLeftOpen() throws Exception {
        call(HttpMethod.GET, "/", null).andExpect(status().isUnauthorized());
        call(HttpMethod.GET, "/algo-que-no-existe", null).andExpect(status().isUnauthorized());
        call(HttpMethod.GET, "/api/no-existe", null).andExpect(status().isUnauthorized());
    }

    // ---- repartidor ----

    @ParameterizedTest(name = "REPARTIDOR {0} {1} -> 403")
    @MethodSource("coordinatorOnly")
    void aDriverCannotDoAnythingTheCoordinatorDoes(HttpMethod method, String path) throws Exception {
        String token = tokenFor("rosa", Role.REPARTIDOR, null);

        call(method, path, token)
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void aDriverCanReachTheirOwnEndpointsAndOnlyThose() throws Exception {
        String token = tokenFor("rosa", Role.REPARTIDOR, null);

        call(HttpMethod.GET, "/api/auth/me", token).andExpect(status().isOk());
        // Sin furgoneta asignada: 409, no 403 (tiene permiso, falta un dato).
        call(HttpMethod.GET, "/api/me/route", token).andExpect(status().isConflict());
    }

    // ---- coordinador ----

    @Test
    void theCoordinatorCanManageButHasNoRouteOfHisOwn() throws Exception {
        String token = tokenFor("ana", Role.COORDINADOR, null);

        call(HttpMethod.GET, "/api/warehouses", token).andExpect(status().isOk());
        call(HttpMethod.GET, "/api/users", token).andExpect(status().isOk());
        call(HttpMethod.GET, "/actuator/metrics", token).andExpect(status().isOk());
        call(HttpMethod.GET, "/api/me/route", token).andExpect(status().isForbidden());
        // Una ruta que no existe es 404 (no 401/403): ya se ha autorizado.
        call(HttpMethod.GET, "/api/no-existe", token).andExpect(status().isNotFound());
    }

    // ---- tokens que no valen ----

    private String craft(String issuer, Instant expiresAt, UUID subject, byte[] key) {
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(issuer).subject(subject.toString())
                .issuedAt(expiresAt.minusSeconds(3600)).expiresAt(expiresAt).claim("role", "COORDINADOR").build();
        JwtEncoder signer = key == null ? encoder
                : new NimbusJwtEncoder(new ImmutableSecret<>(new SecretKeySpec(key, "HmacSHA256")));
        return signer.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    @Test
    void anExpiredTokenIsRejected() throws Exception {
        AppUser user = userService.create("ana", "password-123", Role.COORDINADOR, null);

        call(HttpMethod.GET, "/api/warehouses", craft("rutaflex", Instant.now().minusSeconds(600), user.id(), null))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aTokenFromAnotherIssuerIsRejected() throws Exception {
        AppUser user = userService.create("ana", "password-123", Role.COORDINADOR, null);

        call(HttpMethod.GET, "/api/warehouses", craft("someone-else", Instant.now().plusSeconds(600), user.id(), null))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aTokenSignedWithAnotherKeyIsRejected() throws Exception {
        AppUser user = userService.create("ana", "password-123", Role.COORDINADOR, null);
        byte[] otherKey = "another-key-another-key-another-key!!".getBytes(StandardCharsets.UTF_8);

        call(HttpMethod.GET, "/api/warehouses", craft("rutaflex", Instant.now().plusSeconds(600), user.id(), otherKey))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aTamperedTokenIsRejected() throws Exception {
        String token = tokenFor("ana", Role.COORDINADOR, null);
        String[] parts = token.split("\\.");
        char last = parts[2].charAt(parts[2].length() - 2);
        String tampered = parts[0] + "." + parts[1] + "." + parts[2].substring(0, parts[2].length() - 2)
                + (last == 'A' ? 'B' : 'A') + parts[2].charAt(parts[2].length() - 1);

        call(HttpMethod.GET, "/api/warehouses", tampered).andExpect(status().isUnauthorized());
    }

    @Test
    void aTokenWhosePayloadWasSwappedKeepsTheOldSignatureAndIsRejected() throws Exception {
        String ana = tokenFor("ana", Role.COORDINADOR, null);
        String rosa = tokenFor("rosa", Role.REPARTIDOR, null);
        // Cabecera y firma de la primera con el cuerpo (identidad y rol) de la segunda.
        String forged = ana.split("\\.")[0] + "." + rosa.split("\\.")[1] + "." + ana.split("\\.")[2];

        call(HttpMethod.GET, "/api/warehouses", forged).andExpect(status().isUnauthorized());
    }

    @Test
    void anUnsignedTokenWithAlgNoneIsRejected() throws Exception {
        AppUser user = userService.create("ana", "password-123", Role.COORDINADOR, null);
        java.util.Base64.Encoder b64 = java.util.Base64.getUrlEncoder().withoutPadding();
        String header = b64.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = b64.encodeToString(("{\"iss\":\"rutaflex\",\"sub\":\"" + user.id() + "\",\"exp\":"
                + (Instant.now().getEpochSecond() + 600) + ",\"role\":\"COORDINADOR\"}").getBytes(StandardCharsets.UTF_8));

        call(HttpMethod.GET, "/api/warehouses", header + "." + payload + ".").andExpect(status().isUnauthorized());
        call(HttpMethod.GET, "/api/warehouses", "not-a-token").andExpect(status().isUnauthorized());
    }

    @Test
    void aValidTokenFromAnotherSchemeIsNotAccepted() throws Exception {
        String token = tokenFor("ana", Role.COORDINADOR, null);

        mvc.perform(get("/api/warehouses").header("Authorization", "Basic " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/warehouses").header("Authorization", token)).andExpect(status().isUnauthorized());
    }

    // ---- el rol se lee de la base de datos, no del token ----

    @Test
    void theTokenOfADeletedUserStopsWorkingAtOnce() throws Exception {
        String token = tokenFor("ana", Role.COORDINADOR, null);
        call(HttpMethod.GET, "/api/warehouses", token).andExpect(status().isOk());

        jdbc.update("DELETE FROM app_user WHERE username = 'ana'");

        call(HttpMethod.GET, "/api/warehouses", token).andExpect(status().isUnauthorized());
    }

    @Test
    void aChangeOfRoleTakesEffectWithoutWaitingForTheTokenToExpire() throws Exception {
        String token = tokenFor("ana", Role.COORDINADOR, null);
        call(HttpMethod.GET, "/api/warehouses", token).andExpect(status().isOk());

        // El token sigue diciendo COORDINADOR, pero en la base de datos ya es REPARTIDOR.
        jdbc.update("UPDATE app_user SET role = 'REPARTIDOR' WHERE username = 'ana'");

        call(HttpMethod.GET, "/api/warehouses", token).andExpect(status().isForbidden());
        assertThat(JsonPathHelper.claim(token, "role")).isEqualTo("COORDINADOR");
    }

    /** Lee una afirmación del cuerpo de un token sin verificarlo (solo para comprobar lo que dice). */
    static final class JsonPathHelper {
        static String claim(String token, String name) {
            String payload = new String(java.util.Base64.getUrlDecoder().decode(token.split("\\.")[1]),
                    StandardCharsets.UTF_8);
            return com.jayway.jsonpath.JsonPath.read(payload, "$." + name);
        }
    }
}
