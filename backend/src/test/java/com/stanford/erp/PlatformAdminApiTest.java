package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.stanford.erp.platform.outbox.OutboxProcessor;
import com.stanford.erp.support.RecordingEmailSender;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@AutoConfigureMockMvc
class PlatformAdminApiTest extends AbstractPostgresTest {

    private static final String PASSWORD = "Correct-Horse-9";
    private static final String STRONG = "Brand-New-Passw0rd!";
    private static final Pattern TOKEN = Pattern.compile("#token=([A-Za-z0-9_-]+)");

    record Person(UUID userId, String email, String token) {}

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired OutboxProcessor outbox;
    @Autowired RecordingEmailSender mail;

    Person operator;
    Person regular;

    @BeforeEach
    void setUp() throws Exception {
        mail.clear();
        operator = person();
        makePlatformOperator(operator.userId());
        regular = person();
    }

    @Test
    void onlyOperatorsCanUseThePlatformEndpoints() throws Exception {
        String json = provisionJson("Nope Ltd", slug(), "x-" + UUID.randomUUID() + "@example.com");
        call(get("/api/v1/platform/tenants"), regular.token(), null, null)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("forbidden"));
        call(post("/api/v1/platform/tenants"), regular.token(), null, json).andExpect(status().isForbidden());
        call(put("/api/v1/platform/tenants/" + UUID.randomUUID() + "/status"), regular.token(), null,
                "{\"status\":\"SUSPENDED\"}").andExpect(status().isForbidden());

        call(get("/api/v1/platform/status"), regular.token(), null, null).andExpect(jsonPath("$.operator").value(false));
        call(get("/api/v1/platform/status"), operator.token(), null, null).andExpect(jsonPath("$.operator").value(true));
    }

    @Test
    void provisioningCreatesTheTenantAndInvitesItsFirstAdministrator() throws Exception {
        String slug = slug();
        String boss = "boss-" + UUID.randomUUID() + "@example.com";

        String body = call(post("/api/v1/platform/tenants"), operator.token(), null, provisionJson("Acme Ltd", slug, boss))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.adminStatus").value("INVITED"))
                .andReturn().getResponse().getContentAsString();
        String tenantId = JsonPath.read(body, "$.tenantId");

        call(get("/api/v1/platform/tenants"), operator.token(), null, null)
                .andExpect(jsonPath("$[?(@.slug=='" + slug + "')]").isNotEmpty());

        outbox.processBatch();
        Matcher m = TOKEN.matcher(mail.lastTo(boss).text());
        assertThat(m.find()).isTrue();
        publicPost("/api/v1/auth/invitations/accept",
                "{\"token\":\"" + m.group(1) + "\",\"displayName\":\"Bea Boss\",\"password\":\"" + STRONG + "\"}")
                .andExpect(status().isNoContent());
        String bossToken = login(boss, STRONG);

        call(get("/api/v1/auth/me"), bossToken, null, null)
                .andExpect(jsonPath("$.memberships[?(@.tenantId=='" + tenantId + "')]").isNotEmpty());

        // the first administrator holds every permission, through a protected system role
        int catalogue = JsonPath.read(call(get("/api/v1/permissions"), bossToken, tenantId, null)
                .andReturn().getResponse().getContentAsString(), "$.length()");
        call(get("/api/v1/me/permissions"), bossToken, tenantId, null)
                .andExpect(jsonPath("$.permissions.length()").value(catalogue));
        call(get("/api/v1/roles"), bossToken, tenantId, null)
                .andExpect(jsonPath("$[?(@.name=='Tenant Admin')].system").value(true));
        call(get("/api/v1/members"), bossToken, tenantId, null).andExpect(status().isOk());

        // an operator is not a member: provisioning gives them no access to the data inside
        call(get("/api/v1/roles"), operator.token(), tenantId, null).andExpect(status().isForbidden());
    }

    @Test
    void anExistingAccountBecomesTheAdministratorImmediately() throws Exception {
        String body = call(post("/api/v1/platform/tenants"), operator.token(), null,
                provisionJson("Beta Ltd", slug(), regular.email()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.adminStatus").value("ADDED"))
                .andReturn().getResponse().getContentAsString();
        String tenantId = JsonPath.read(body, "$.tenantId");

        call(get("/api/v1/me/permissions"), regular.token(), tenantId, null).andExpect(status().isOk());
        assertThat(mail.sentTo(regular.email())).isEmpty();
    }

    @Test
    void slugsAreUniqueAndValidated() throws Exception {
        String slug = slug();
        String admin = "a-" + UUID.randomUUID() + "@example.com";
        call(post("/api/v1/platform/tenants"), operator.token(), null, provisionJson("One", slug, admin))
                .andExpect(status().isCreated());
        call(post("/api/v1/platform/tenants"), operator.token(), null,
                provisionJson("Two", slug, "b-" + UUID.randomUUID() + "@example.com"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("duplicate"));
        call(post("/api/v1/platform/tenants"), operator.token(), null, provisionJson("Bad", "Bad Slug!", admin))
                .andExpect(status().isBadRequest());
    }

    @Test
    void suspendingAnOrganizationLocksEveryoneOutAndReactivatingRestoresAccess() throws Exception {
        String body = call(post("/api/v1/platform/tenants"), operator.token(), null,
                provisionJson("Gamma Ltd", slug(), regular.email()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String tenantId = JsonPath.read(body, "$.tenantId");
        call(get("/api/v1/me/permissions"), regular.token(), tenantId, null).andExpect(status().isOk());

        call(put("/api/v1/platform/tenants/" + tenantId + "/status"), operator.token(), null, "{\"status\":\"SUSPENDED\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUSPENDED"));
        call(get("/api/v1/me/permissions"), regular.token(), tenantId, null).andExpect(status().isForbidden());
        call(get("/api/v1/auth/me"), regular.token(), null, null)
                .andExpect(jsonPath("$.memberships[?(@.tenantId=='" + tenantId + "')]").isEmpty());

        call(put("/api/v1/platform/tenants/" + tenantId + "/status"), operator.token(), null, "{\"status\":\"ACTIVE\"}")
                .andExpect(status().isOk());
        call(get("/api/v1/me/permissions"), regular.token(), tenantId, null).andExpect(status().isOk());

        // the organization's own audit trail records what the platform did
        call(get("/api/v1/audit-events?entityType=tenant"), regular.token(), tenantId, null)
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].action").value("tenant.reactivated"))
                .andExpect(jsonPath("$.items[1].action").value("tenant.suspended"))
                .andExpect(jsonPath("$.items[2].action").value("tenant.provisioned"));
    }

    // ---------------- helpers ----------------

    private ResultActions call(MockHttpServletRequestBuilder builder, String token, String tenantId, String json)
            throws Exception {
        builder.header("Authorization", "Bearer " + token);
        if (tenantId != null) {
            builder.header("X-Tenant-Id", tenantId);
        }
        if (json != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mvc.perform(builder);
    }

    private ResultActions publicPost(String path, String json) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String login(String email, String password) throws Exception {
        String body = publicPost("/api/v1/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private static String provisionJson(String name, String slug, String adminEmail) {
        return "{\"name\":\"" + name + "\",\"slug\":\"" + slug + "\",\"adminEmail\":\"" + adminEmail + "\"}";
    }

    private static String slug() {
        return "org-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private Person person() throws Exception {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        UUID userId = jdbc.queryForObject(
                "insert into identity.users (email, display_name, password_hash) values (?, 'Test User', ?) returning id",
                UUID.class, email, encoder.encode(PASSWORD));
        return new Person(userId, email, login(email, PASSWORD));
    }
}