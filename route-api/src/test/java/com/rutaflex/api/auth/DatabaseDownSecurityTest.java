package com.rutaflex.api.auth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rutaflex.api.AbstractApiTest;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Si la base de datos no responde, un token válido no es un 401: es un 503, y el cliente no cierra la sesión. */
@WithAnonymousUser
class DatabaseDownSecurityTest extends AbstractApiTest {

    @MockitoSpyBean
    UserService users;

    @Test
    void whenTheUserCannotBeLookedUpTheAnswerIs503NotAnExpiredSession() throws Exception {
        String token = tokenFor("ana", Role.COORDINADOR, null);
        doThrow(new DataAccessResourceFailureException("connection refused")).when(users).find(any());

        mvc.perform(get("/api/warehouses").header("Authorization", "Bearer " + token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("The service is temporarily unavailable"));
    }

    @Test
    void aTokenThatIsReallyBadIsStillA401EvenWithTheDatabaseDown() throws Exception {
        doThrow(new DataAccessResourceFailureException("connection refused")).when(users).find(any());

        mvc.perform(get("/api/warehouses").header("Authorization", "Bearer not-a-token"))
                .andExpect(status().isUnauthorized());
    }
}
