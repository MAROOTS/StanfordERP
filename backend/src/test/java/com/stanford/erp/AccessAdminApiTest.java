package com.stanford.erp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@AutoConfigureMockMvc
class AccessAdminApiTest extends AbstractPostgresTest {

    private static final String PASSWORD = "Correct-Horse-9";
    private static final String[] ADMIN = {
            "identity.role.read", "identity.role.manage", "identity.member.read", "identity.member.manage",
            "organization.company.read", "platform.audit.read"};
    private static final String[] LIMITED = {   // like ADMIN but without platform.audit.read
            "identity.role.read", "identity.role.manage", "identity.member.read", "identity.member.manage",
            "organization.company.read"};

    record Actor(UUID userId, String email, String token) {}

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    UUID tenantA;
    UUID tenantB;
    Actor adminA;
    Actor limitedA;
    Actor adminB;

    @BeforeEach
    void setUp() throws Exception {
        tenantA = newTenant();
        tenantB = newTenant();
        adminA = member(tenantA, ADMIN);
        limitedA = member(tenantA, LIMITED);
        adminB = member(tenantB, ADMIN);
    }

    @Test
    void adminCanCreateUpdateAndDeleteARole() throws Exception {
        String id = createRole(adminA, tenantA, "Clerks", "organization.company.read");
        call(get("/api/v1/roles"), adminA, tenantA, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.name=='Clerks')]").isNotEmpty());

        call(put("/api/v1/roles/" + id), adminA, tenantA,
                roleJson("Clerks II", "organization.company.read", "identity.role.read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Clerks II"))
                .andExpect(jsonPath("$.permissions.length()").value(2));

        call(delete("/api/v1/roles/" + id), adminA, tenantA, null).andExpect(status().isNoContent());
        call(get("/api/v1/roles"), adminA, tenantA, null)
                .andExpect(jsonPath("$[?(@.name=='Clerks II')]").isEmpty());

        call(get("/api/v1/audit-events?entityType=role"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(3));
    }

    @Test
    void systemRolesCannotBeChanged() throws Exception {
        UUID system = asContext(null, tenantA, () -> jdbc.queryForObject(
                "insert into identity.roles (tenant_id, name, is_system) values (?, 'Platform Admin', true) returning id",
                UUID.class, tenantA));
        call(put("/api/v1/roles/" + system), adminA, tenantA, roleJson("Renamed"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("system_role"));
        call(delete("/api/v1/roles/" + system), adminA, tenantA, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("system_role"));
    }

    @Test
    void youCannotGrantPermissionsYouDoNotHold() throws Exception {
        call(post("/api/v1/roles"), limitedA, tenantA, roleJson("Sneaky", "organization.company.manage"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("cannot_grant"));
        call(post("/api/v1/roles"), limitedA, tenantA, roleJson("Fine", "organization.company.read"))
                .andExpect(status().isCreated());
    }

    @Test
    void unknownPermissionsAreRejected() throws Exception {
        call(post("/api/v1/roles"), adminA, tenantA, roleJson("Odd", "nope.nothing"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unknown_permission"));
    }

    @Test
    void membersAreAddedByEmail() throws Exception {
        Actor newcomer = user();
        String roleId = createRole(adminA, tenantA, "Clerks", "organization.company.read");

        call(post("/api/v1/members"), adminA, tenantA, addMemberJson(newcomer.email(), roleId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(newcomer.email()))
                .andExpect(jsonPath("$.roles[0].name").value("Clerks"));
        call(get("/api/v1/members"), adminA, tenantA, null)
                .andExpect(jsonPath("$[?(@.email=='" + newcomer.email() + "')]").isNotEmpty());

        call(post("/api/v1/members"), adminA, tenantA, addMemberJson(newcomer.email()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("already_member"));
        call(post("/api/v1/members"), adminA, tenantA, addMemberJson("nobody-" + UUID.randomUUID() + "@example.com"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("user_not_found"));
    }

    @Test
    void suspendedAndRemovedMembersLoseAccessImmediately() throws Exception {
        Actor newcomer = user();
        call(get("/api/v1/me/permissions"), newcomer.token(), tenantA, null).andExpect(status().isForbidden());

        String body = call(post("/api/v1/members"), adminA, tenantA, addMemberJson(newcomer.email()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String membershipId = JsonPath.read(body, "$.membershipId");
        call(get("/api/v1/me/permissions"), newcomer.token(), tenantA, null).andExpect(status().isOk());

        call(put("/api/v1/members/" + membershipId + "/status"), adminA, tenantA, "{\"status\":\"SUSPENDED\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUSPENDED"));
        call(get("/api/v1/me/permissions"), newcomer.token(), tenantA, null).andExpect(status().isForbidden());

        call(put("/api/v1/members/" + membershipId + "/status"), adminA, tenantA, "{\"status\":\"ACTIVE\"}")
                .andExpect(status().isOk());
        call(get("/api/v1/me/permissions"), newcomer.token(), tenantA, null).andExpect(status().isOk());

        call(delete("/api/v1/members/" + membershipId), adminA, tenantA, null).andExpect(status().isNoContent());
        call(get("/api/v1/me/permissions"), newcomer.token(), tenantA, null).andExpect(status().isForbidden());
        call(get("/api/v1/members"), adminA, tenantA, null)
                .andExpect(jsonPath("$[?(@.email=='" + newcomer.email() + "')]").isEmpty());

        call(post("/api/v1/members"), adminA, tenantA, addMemberJson(newcomer.email())).andExpect(status().isCreated());
        call(get("/api/v1/me/permissions"), newcomer.token(), tenantA, null).andExpect(status().isOk());
    }

    @Test
    void aRoleThatIsInUseCannotBeDeleted() throws Exception {
        Actor newcomer = user();
        String roleId = createRole(adminA, tenantA, "Clerks", "organization.company.read");
        call(post("/api/v1/members"), adminA, tenantA, addMemberJson(newcomer.email(), roleId))
                .andExpect(status().isCreated());
        call(delete("/api/v1/roles/" + roleId), adminA, tenantA, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("role_in_use"));
    }

    @Test
    void theLastAdministratorCannotBeRemovedOrDowngraded() throws Exception {
        UUID tenantC = newTenant();
        Actor adminC = member(tenantC, ADMIN);
        String self = membershipId(adminC, tenantC, adminC.email());

        call(delete("/api/v1/members/" + self), adminC, tenantC, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("last_admin"));
        call(put("/api/v1/members/" + self + "/status"), adminC, tenantC, "{\"status\":\"SUSPENDED\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("last_admin"));
        call(put("/api/v1/members/" + self + "/roles"), adminC, tenantC, "{\"roleIds\":[]}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("last_admin"));
        call(get("/api/v1/members"), adminC, tenantC, null)   // the failed attempts changed nothing
                .andExpect(jsonPath("$[?(@.email=='" + adminC.email() + "')].status").value("ACTIVE"));

        // once a second administrator exists, the first may leave
        Actor second = user();
        String coAdmins = createRole(adminC, tenantC, "Co-admins", "identity.member.manage", "identity.role.manage");
        call(post("/api/v1/members"), adminC, tenantC, addMemberJson(second.email(), coAdmins))
                .andExpect(status().isCreated());
        call(delete("/api/v1/members/" + self), adminC, tenantC, null).andExpect(status().isNoContent());
    }

    @Test
    void youCannotManageSomeoneWithMoreAccessThanYou() throws Exception {
        String adminMembership = membershipId(limitedA, tenantA, adminA.email());
        call(put("/api/v1/members/" + adminMembership + "/status"), limitedA, tenantA, "{\"status\":\"SUSPENDED\"}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("cannot_manage"));
    }

    @Test
    void accessAdministrationIsTenantIsolated() throws Exception {
        String roleId = createRole(adminA, tenantA, "Clerks", "organization.company.read");
        String adminAMembership = membershipId(adminA, tenantA, adminA.email());

        call(get("/api/v1/roles"), adminB, tenantB, null)
                .andExpect(jsonPath("$[?(@.name=='Clerks')]").isEmpty());
        call(put("/api/v1/roles/" + roleId), adminB, tenantB, roleJson("Hijacked"))
                .andExpect(status().isNotFound());
        call(put("/api/v1/members/" + adminAMembership + "/status"), adminB, tenantB, "{\"status\":\"SUSPENDED\"}")
                .andExpect(status().isNotFound());
        call(get("/api/v1/members"), adminB, tenantB, null)
                .andExpect(jsonPath("$[?(@.email=='" + adminA.email() + "')]").isEmpty());
    }

    @Test
    void changesAreAudited() throws Exception {
        Actor newcomer = user();
        call(post("/api/v1/members"), adminA, tenantA, addMemberJson(newcomer.email())).andExpect(status().isCreated());

        call(get("/api/v1/audit-events?entityType=membership"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items[0].action").value("membership.added"))
                .andExpect(jsonPath("$.items[0].summary.after.userId").value(newcomer.userId().toString()));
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

    private String createRole(Actor actor, UUID tenant, String name, String... permissions) throws Exception {
        String body = call(post("/api/v1/roles"), actor, tenant, roleJson(name, permissions))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private String membershipId(Actor viewer, UUID tenant, String email) throws Exception {
        String body = call(get("/api/v1/members"), viewer, tenant, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(body, "$[?(@.email=='" + email + "')].membershipId");
        return ids.get(0);
    }

    private static String roleJson(String name, String... permissions) {
        StringBuilder list = new StringBuilder();
        for (String p : permissions) {
            if (list.length() > 0) list.append(',');
            list.append('"').append(p).append('"');
        }
        return "{\"name\":\"" + name + "\",\"description\":null,\"permissions\":[" + list + "]}";
    }

    private static String addMemberJson(String email, String... roleIds) {
        StringBuilder list = new StringBuilder();
        for (String id : roleIds) {
            if (list.length() > 0) list.append(',');
            list.append('"').append(id).append('"');
        }
        return "{\"email\":\"" + email + "\",\"roleIds\":[" + list + "]}";
    }

    private UUID newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject(
                "insert into platform.tenants (slug, name) values (?, ?) returning id", UUID.class, slug, slug);
    }

    /** An account with no memberships anywhere. */
    private Actor user() throws Exception {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        UUID userId = jdbc.queryForObject(
                "insert into identity.users (email, display_name, password_hash) values (?, 'Test User', ?) returning id",
                UUID.class, email, encoder.encode(PASSWORD));
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return new Actor(userId, email, JsonPath.read(body, "$.accessToken"));
    }

    /** An account that is a member of the tenant holding exactly these permissions. */
    private Actor member(UUID tenant, String... permissions) throws Exception {
        Actor actor = user();
        asContext(actor.userId(), tenant, () -> jdbc.update(
                "insert into identity.tenant_memberships (tenant_id, user_id) values (?, ?)", tenant, actor.userId()));
        grantPermissions(tenant, actor.userId(), permissions);
        return actor;
    }
}