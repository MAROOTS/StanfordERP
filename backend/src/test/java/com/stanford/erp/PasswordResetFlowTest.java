package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.stanford.erp.platform.mail.EmailMessage;
import com.stanford.erp.platform.outbox.OutboxProcessor;
import com.stanford.erp.identity.TokenService;
import com.stanford.erp.support.RecordingEmailSender;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
class PasswordResetFlowTest extends AbstractPostgresTest {

    private static final String OLD = "Old-Passw0rd-1";
    private static final String NEW = "Brand-New-Passw0rd!";
    private static final Pattern TOKEN = Pattern.compile("#token=([A-Za-z0-9_-]+)");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired OutboxProcessor outbox;
    @Autowired RecordingEmailSender mail;

    String email;
    UUID userId;

    @BeforeEach
    void setUp() {
        mail.clear();
        email = "reset-" + UUID.randomUUID() + "@example.com";
        userId = jdbc.queryForObject(
                "insert into identity.users (email, display_name, password_hash) values (?, 'Rita Reset', ?) returning id",
                UUID.class, email, encoder.encode(OLD));
    }

    @Test
    void resetReplacesThePasswordAndSignsEveryoneOut() throws Exception {
        String refreshToken = JsonPath.read(login(email, OLD).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.refreshToken");

        request(email).andExpect(status().isAccepted());
        outbox.processBatch();
        String token = tokenFrom(mail.lastTo(email));

        confirm(token, "short").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("weak_password"));
        confirm(token, NEW).andExpect(status().isNoContent());   // the weak attempt did not burn the link

        login(email, OLD).andExpect(status().isUnauthorized());
        login(email, NEW).andExpect(status().isOk());
        refresh(refreshToken).andExpect(status().isUnauthorized());   // old sessions are revoked

        confirm(token, "Another-Passw0rd-2").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_link"));   // single use
    }

    @Test
    void unknownEmailsGetTheSameAnswerAndNoEmail() throws Exception {
        String stranger = "nobody-" + UUID.randomUUID() + "@example.com";
        request(stranger).andExpect(status().isAccepted());
        outbox.processBatch();
        assertThat(mail.sentTo(stranger)).isEmpty();
    }

    @Test
    void aNewRequestInvalidatesTheOlderLink() throws Exception {
        request(email).andExpect(status().isAccepted());
        request(email).andExpect(status().isAccepted());
        outbox.processBatch();

        List<EmailMessage> messages = mail.sentTo(email);
        assertThat(messages).hasSize(2);
        List<String> tokens = messages.stream().map(PasswordResetFlowTest::tokenFrom).toList();
        List<String> usedTokens = tokens.stream().filter(this::isUsed).toList();
        List<String> activeTokens = tokens.stream().filter(token -> !isUsed(token)).toList();
        assertThat(usedTokens).hasSize(1);
        assertThat(activeTokens).hasSize(1);
        confirm(usedTokens.get(0), NEW).andExpect(status().isBadRequest());
        confirm(activeTokens.get(0), NEW).andExpect(status().isNoContent());
    }

    @Test
    void expiredLinksAreRejected() throws Exception {
        request(email).andExpect(status().isAccepted());
        outbox.processBatch();
        String token = tokenFrom(mail.lastTo(email));
        jdbc.update("update identity.password_reset_tokens set expires_at = now() - interval '1 minute' where user_id = ?",
                userId);
        confirm(token, NEW).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_link"));
    }

    @Test
    void aResetAlsoLiftsAnAccountLockout() throws Exception {
        for (int i = 0; i < 5; i++) {
            login(email, "wrong-password-" + i).andExpect(status().isUnauthorized());
        }
        login(email, OLD).andExpect(status().isUnauthorized());   // locked, even with the right password

        request(email).andExpect(status().isAccepted());
        outbox.processBatch();
        confirm(tokenFrom(mail.lastTo(email)), NEW).andExpect(status().isNoContent());
        login(email, NEW).andExpect(status().isOk());
    }

    // ---------------- helpers ----------------

    private ResultActions request(String address) throws Exception {
        return publicPost("/api/v1/auth/password-reset/request", "{\"email\":\"" + address + "\"}");
    }

    private ResultActions confirm(String token, String password) throws Exception {
        return publicPost("/api/v1/auth/password-reset/confirm",
                "{\"token\":\"" + token + "\",\"password\":\"" + password + "\"}");
    }

    private ResultActions login(String address, String password) throws Exception {
        return publicPost("/api/v1/auth/login", "{\"email\":\"" + address + "\",\"password\":\"" + password + "\"}");
    }

    private ResultActions refresh(String token) throws Exception {
        return publicPost("/api/v1/auth/refresh", "{\"refreshToken\":\"" + token + "\"}");
    }

    private ResultActions publicPost(String path, String json) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private boolean isUsed(String token) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select used_at is not null from identity.password_reset_tokens where token_hash = ?",
                Boolean.class, TokenService.hash(token)));
    }

    private static String tokenFrom(EmailMessage message) {
        Matcher m = TOKEN.matcher(message.text());
        assertThat(m.find()).as("the email contains a reset link").isTrue();
        return m.group(1);
    }
}
