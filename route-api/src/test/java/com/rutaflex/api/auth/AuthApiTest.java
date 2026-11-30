package com.rutaflex.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.rutaflex.api.AbstractApiTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.web.servlet.ResultActions;

/** El inicio de sesión: sin usuario simulado, como llegaría un cliente real. */
@WithAnonymousUser
class AuthApiTest extends AbstractApiTest {

    @Autowired
    JwtDecoder decoder;

    private ResultActions attempt(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\": \"%s\", \"password\": \"%s\"}".formatted(username, password)));
    }

    @Test
    void validCredentialsGiveATokenThatIdentifiesTheUserAndExpiresInAShift() throws Exception {
        AppUser user = userService.create("ana", "password-123", Role.COORDINADOR, null);

        String body = attempt("ana", "password-123")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.username").value("ana"))
                .andExpect(jsonPath("$.user.role").value("COORDINADOR"))
                .andExpect(jsonPath("$.user.id").value(user.id().toString()))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.user.password").doesNotExist())
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        Jwt jwt = decoder.decode(JsonPath.read(body, "$.accessToken"));
        assertThat(jwt.getSubject()).isEqualTo(user.id().toString());
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("rutaflex");
        assertThat(jwt.<String>getClaim("role")).isEqualTo("COORDINADOR");
        assertThat(Duration.between(Instant.now(), jwt.getExpiresAt()).toMinutes()).isBetween(478L, 480L);
        assertThat(JsonPath.<String>read(body, "$.expiresAt")).isNotBlank();
    }

    @Test
    void theUsernameIsCaseInsensitive() throws Exception {
        userService.create("Ana.Lopez", "password-123", Role.COORDINADOR, null);

        attempt("ANA.LOPEZ", "password-123").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("ana.lopez"));
    }

    @Test
    void theTokenOpensTheProtectedEndpoints() throws Exception {
        String token = tokenFor("ana", Role.COORDINADOR, null);

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("ana"))
                .andExpect(jsonPath("$.role").value("COORDINADOR"));
        mvc.perform(get("/api/warehouses").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void aWrongPasswordAndAnUnknownUserGetExactlyTheSameAnswer() throws Exception {
        userService.create("ana", "password-123", Role.COORDINADOR, null);

        String wrongPassword = attempt("ana", "not-the-password")
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andReturn().getResponse().getContentAsString();
        String unknownUser = attempt("nobody", "not-the-password")
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        // No se puede saber por la respuesta si el usuario existe.
        assertThat(unknownUser).isEqualTo(wrongPassword);
        assertThat(wrongPassword).contains("Invalid username or password").doesNotContain("ana");
    }

    @Test
    void missingFieldsAreABadRequest() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.username").exists())
                .andExpect(jsonPath("$.errors.password").exists());
        attempt("", "x").andExpect(status().isBadRequest());
    }

    @Test
    void afterFiveFailuresInARowEvenTheRightPasswordIsRefusedForAWhile() throws Exception {
        userService.create("ana", "password-123", Role.COORDINADOR, null);
        userService.create("luis", "password-123", Role.COORDINADOR, null);

        for (int i = 0; i < 5; i++) {
            attempt("ana", "wrong-" + i).andExpect(status().isUnauthorized());
        }

        attempt("ana", "password-123").andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        // Otro usuario no se ve afectado.
        attempt("luis", "password-123").andExpect(status().isOk());
    }

    @Test
    void aSuccessfulLoginClearsThePreviousFailures() throws Exception {
        userService.create("ana", "password-123", Role.COORDINADOR, null);
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 4; i++) {
                attempt("ana", "wrong-" + i).andExpect(status().isUnauthorized());
            }
            attempt("ana", "password-123").andExpect(status().isOk());
        }
    }

    @Test
    void theDemoFlagIsPublicAndOffByDefault() throws Exception {
        mvc.perform(get("/api/auth/config")).andExpect(status().isOk()).andExpect(jsonPath("$.demo").value(false));
    }

    @Test
    void twentyParallelGuessesAreNotAllChecked() throws Exception {
        userService.create("victima", "password-123", Role.COORDINADOR, null);
        ExecutorService pool = Executors.newFixedThreadPool(20);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> statuses = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                String guess = "intento-" + i;
                statuses.add(pool.submit(() -> {
                    go.await();
                    return attempt("victima", guess).andReturn().getResponse().getStatus();
                }));
            }
            go.countDown();

            int rejectedAsWrong = 0;
            int blocked = 0;
            for (Future<Integer> status : statuses) {
                int code = status.get();
                if (code == 401) {
                    rejectedAsWrong++;
                } else if (code == 429) {
                    blocked++;
                }
            }

            // Solo 5 llegan a comprobar la contraseña; los otros 15 se bloquean sin comprobarla.
            assertThat(rejectedAsWrong).isEqualTo(5);
            assertThat(blocked).isEqualTo(15);
        } finally {
            pool.shutdownNow();
        }
    }
}
