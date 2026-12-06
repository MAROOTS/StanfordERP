package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@AutoConfigureMockMvc
class AuthIntegrationTest extends AbstractPostgresTest {

    private static final String PASSWORD = "Correct-Horse-9";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    String email;

    @BeforeEach
    void createUser() {
        email = "u-" + UUID.randomUUID() + "@example.com";
        jdbc.update("insert into identity.users (email, display_name, password_hash) values (?, 'Test User', ?)",
                email, encoder.encode(PASSWORD));
    }

    private ResultActions login(String emailValue, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + emailValue + "\",\"password\":\"" + password + "\"}"));
    }

    private ResultActions refresh(String token) throws Exception {
        return mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + token + "\"}"));
    }

    private String field(ResultActions r, String path) throws Exception {
        return JsonPath.read(r.andReturn().getResponse().getContentAsString(), path);
    }

    @Test
    void loginReturnsTokensAndMeWorks() throws Exception {
        ResultActions r = login(email, PASSWORD).andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"));
        String access = field(r, "$.accessToken");

        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email));
    }

    @Test
    void protectedEndpointNeedsToken() throws Exception {
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer not.a.jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordAndUnknownEmailLookIdentical() throws Exception {
        String wrong = login(email, "nope").andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        String unknown = login("nobody-" + UUID.randomUUID() + "@example.com", "nope")
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        assertThat(wrong).isEqualTo(unknown);
    }

    @Test
    void accountLocksAfterFiveFailures() throws Exception {
        for (int i = 0; i < 5; i++) {
            login(email, "wrong-" + i).andExpect(status().isUnauthorized());
        }
        login(email, PASSWORD).andExpect(status().isUnauthorized()); // correct password, but locked
    }

    @Test
    void refreshRotatesAndReuseKillsTheSession() throws Exception {
        String r1 = field(login(email, PASSWORD).andExpect(status().isOk()), "$.refreshToken");

        ResultActions second = refresh(r1).andExpect(status().isOk());
        String r2 = field(second, "$.refreshToken");
        assertThat(r2).isNotEqualTo(r1);

        refresh(r1).andExpect(status().isUnauthorized()); // replay of a used token
        refresh(r2).andExpect(status().isUnauthorized()); // session was revoked by the replay
    }

    @Test
    void logoutRevokesRefreshToken() throws Exception {
        String r1 = field(login(email, PASSWORD).andExpect(status().isOk()), "$.refreshToken");
        mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + r1 + "\"}")).andExpect(status().isNoContent());
        refresh(r1).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidBodyIsABadRequestNotAnUnauthorized() throws Exception {
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"\",\"password\":\"\"}")).andExpect(status().isBadRequest());
    }
}