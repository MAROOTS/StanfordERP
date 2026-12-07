package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
class InvitationFlowTest extends AbstractPostgresTest {

    private static final String PASSWORD = "Correct-Horse-9";
    private static final String STRONG = "Brand-New-Passw0rd!";
    private static final Pattern TOKEN = Pattern.compile("#token=([A-Za-z0-9_-]+)");
    private static final String[] ADMIN = {
            "identity.role.read", "identity.role.manage", "identity.member.read", "identity.member.manage",
            "organization.company.read", "organization.company.manage", "platform.audit.read"};
    private static final String[] LIMITED = {"identity.role.read", "identity.member.read", "identity.member.manage"};

    record Actor(UUID userId, String email, String token) {}

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired OutboxProcessor outbox;
    @Autowired RecordingEmailSender mail;

    UUID tenantA;
    UUID tenantB;
    String tenantAName;
    Actor adminA;
    Actor limitedA;
    Actor adminB;

    @BeforeEach
    void setUp() throws Exception {
        mail.clear();
        tenantAName = "acme-" + UUID.randomUUID().toString().substring(0, 8);
        tenantA = newTenant(tenantAName);
        tenantB = newTenant("beta-" + UUID.randomUUID().toString().substring(0, 8));
        adminA = member(tenantA, ADMIN);
        limitedA = member(tenantA, LIMITED);
        adminB = member(tenantB, ADMIN);
    }

    @Test
    void invitedPersonCanJoinAndSignIn() throws Exception {
        String email = newEmail();
        String roleId = createRole(adminA, tenantA, "Clerks", "organization.company.read");

        call(post("/api/v1/invitations"), adminA, tenantA, inviteJson(email, roleId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.roles[0].name").value("Clerks"));
        assertThat(mail.sentTo(email)).isEmpty();   // nothing leaves until the outbox worker runs
        outbox.processBatch();
        String token = tokenFrom(email);
        assertThat(mail.lastTo(email).subject()).contains(tenantAName);

        publicPost("/api/v1/auth/invitations/preview", "{\"token\":\"" + token + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.tenantName").value(tenantAName));

        accept(token, "Nina New", "short").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("weak_password"));
        accept(token, "Nina New", STRONG).andExpect(status().isNoContent());   // the weak attempt did not burn the link

        String access = login(email, STRONG);
        call(get("/api/v1/me/permissions"), access, tenantA, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.permissions[0]").value("organization.company.read"));

        accept(token, "Someone Else", STRONG).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_link"));   // single use

        call(get("/api/v1/members"), adminA, tenantA, null)
                .andExpect(jsonPath("$[?(@.email=='" + email + "')]").isNotEmpty());
        call(get("/api/v1/invitations"), adminA, tenantA, null)
                .andExpect(jsonPath("$[?(@.email=='" + email + "')]").isEmpty());
        call(get("/api/v1/audit-events?entityType=invitation"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].action").value("invitation.accepted"))
                .andExpect(jsonPath("$.items[1].action").value("invitation.created"));
    }

    @Test
    void existingAccountsAndDuplicateInvitesAreRefused() throws Exception {
        call(post("/api/v1/invitations"), adminA, tenantA, inviteJson(limitedA.email()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("already_registered"));

        String email = newEmail();
        call(post("/api/v1/invitations"), adminA, tenantA, inviteJson(email)).andExpect(status().isCreated());
        call(post("/api/v1/invitations"), adminA, tenantA, inviteJson(email))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("already_invited"));
    }

    @Test
    void resendingReplacesTheLinkAndRevokingKillsIt() throws Exception {
        String email = newEmail();
        String body = call(post("/api/v1/invitations"), adminA, tenantA, inviteJson(email))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        outbox.processBatch();
        String first = tokenFrom(email);

        call(post("/api/v1/invitations/" + id + "/resend"), adminA, tenantA, null).andExpect(status().isOk());
        outbox.processBatch();
        String second = tokenFrom(email);
        assertThat(second).isNotEqualTo(first);
        preview(first).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_link"));
        preview(second).andExpect(status().isOk());

        call(delete("/api/v1/invitations/" + id), adminA, tenantA, null).andExpect(status().isNoContent());
        preview(second).andExpect(status().isBadRequest());
        call(post("/api/v1/invitations"), adminA, tenantA, inviteJson(email)).andExpect(status().isCreated()); // may re-invite
    }

    @Test
    void expiredInvitationsCannotBeUsed() throws Exception {
        String email = newEmail();
        call(post("/api/v1/invitations"), adminA, tenantA, inviteJson(email)).andExpect(status().isCreated());
        outbox.processBatch();
        String token = tokenFrom(email);

        asContext(null, tenantA, () -> jdbc.update(
                "update identity.invitations set expires_at = now() - interval '1 minute' "
                        + "where tenant_id = ? and lower(email) = lower(?)", tenantA, email));

        preview(token).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_link"));
        accept(token, "Late Larry", STRONG).andExpect(status().isBadRequest());
        call(get("/api/v1/invitations"), adminA, tenantA, null)
                .andExpect(jsonPath("$[?(@.email=='" + email + "')].expired").value(true));
    }

    @Test
    void youCannotInviteSomeoneIntoAccessYouDoNotHold() throws Exception {
        String powerful = createRole(adminA, tenantA, "Managers", "organization.company.manage");
        call(post("/api/v1/invitations"), limitedA, tenantA, inviteJson(newEmail(), powerful))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("cannot_grant"));
    }

    @Test
    void invitationsAreTenantIsolated() throws Exception {
        String body = call(post("/api/v1/invitations"), adminA, tenantA, inviteJson(newEmail()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");

        call(get("/api/v1/invitations"), adminB, tenantB, null).andExpect(jsonPath("$.length()").value(0));
        call(post("/api/v1/invitations/" + id + "/resend"), adminB, tenantB, null).andExpect(status().isNotFound());
        call(delete("/api/v1/invitations/" + id), adminB, tenantB, null).andExpect(status().isNotFound());
    }

    // ---------------- helpers ----------------

    private ResultActions call(MockHttpServletRequestBuilder builder, Actor actor, UUID tenant, String json)
            throws Exception {
        return call(builder, actor.token(), tenant, json);
    }

    private ResultActions call(MockHttpServletRequestBuilder builder, String token, UUID tenant, String json)
            throws Exception {
        builder.header("Authorization", "Bearer " + token).header("X-Tenant-Id", tenant.toString());
        if (json != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mvc.perform(builder);
    }

    private ResultActions publicPost(String path, String json) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions preview(String token) throws Exception {
        return publicPost("/api/v1/auth/invitations/preview", "{\"token\":\"" + token + "\"}");
    }

    private ResultActions accept(String token, String name, String password) throws Exception {
        return publicPost("/api/v1/auth/invitations/accept",
                "{\"token\":\"" + token + "\",\"displayName\":\"" + name + "\",\"password\":\"" + password + "\"}");
    }

    private String tokenFrom(String email) {
        Matcher m = TOKEN.matcher(mail.lastTo(email).text());
        assertThat(m.find()).as("email to %s contains an invitation link", email).isTrue();
        return m.group(1);
    }

    private String login(String email, String password) throws Exception {
        String body = publicPost("/api/v1/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private String createRole(Actor actor, UUID tenant, String name, String... permissions) throws Exception {
        StringBuilder list = new StringBuilder();
        for (String p : permissions) {
            if (list.length() > 0) list.append(',');
            list.append('"').append(p).append('"');
        }
        String body = call(post("/api/v1/roles"), actor, tenant,
                "{\"name\":\"" + name + "\",\"description\":null,\"permissions\":[" + list + "]}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private static String inviteJson(String email, String... roleIds) {
        StringBuilder list = new StringBuilder();
        for (String id : roleIds) {
            if (list.length() > 0) list.append(',');
            list.append('"').append(id).append('"');
        }
        return "{\"email\":\"" + email + "\",\"roleIds\":[" + list + "]}";
    }

    private static String newEmail() {
        return "new-" + UUID.randomUUID() + "@example.com";
    }

    private UUID newTenant(String name) {
        return jdbc.queryForObject("insert into platform.tenants (slug, name) values (?, ?) returning id",
                UUID.class, name, name);
    }

    private Actor member(UUID tenant, String... permissions) throws Exception {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        UUID userId = jdbc.queryForObject(
                "insert into identity.users (email, display_name, password_hash) values (?, 'Test User', ?) returning id",
                UUID.class, email, encoder.encode(PASSWORD));
        asContext(userId, tenant, () -> jdbc.update(
                "insert into identity.tenant_memberships (tenant_id, user_id) values (?, ?)", tenant, userId));
        grantPermissions(tenant, userId, permissions);
        return new Actor(userId, email, login(email, PASSWORD));
    }
}