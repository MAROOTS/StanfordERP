package com.stanford.erp;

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

@AutoConfigureMockMvc
class TenantIsolationApiTest extends AbstractPostgresTest {

    private static final String PASSWORD = "Correct-Horse-9";
    private static final String TENANT_HEADER = "X-Tenant-Id";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    UUID tenantA;
    UUID tenantB;
    UUID userId;
    String email;

    @BeforeEach
    void setUp() {
        tenantA = newTenant();
        tenantB = newTenant();
        email = "u-" + UUID.randomUUID() + "@example.com";
        userId = jdbc.queryForObject(
                "insert into identity.users (email, display_name, password_hash) values (?, 'T', ?) returning id",
                UUID.class, email, encoder.encode(PASSWORD));

        // user is a member of tenant A ONLY
        asContext(null, tenantA, () -> {
            jdbc.update("insert into identity.tenant_memberships (tenant_id, user_id) values (?, ?)", tenantA, userId);
            jdbc.update("insert into identity.roles (tenant_id, name) values (?, 'admin-a')", tenantA);
            return null;
        });
        asContext(null, tenantB, () -> {
            jdbc.update("insert into identity.roles (tenant_id, name) values (?, 'admin-b')", tenantB);
            return null;
        });
    }

    private String login(String jsonPathExpr) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, jsonPathExpr);
    }

    @Test
    void memberSeesOnlyTheirTenantsRoles() throws Exception {
        grantPermissions(tenantA, userId, "identity.role.read");
        mvc.perform(get("/api/v1/roles")
                        .header("Authorization", "Bearer " + login("$.accessToken"))
                        .header(TENANT_HEADER, tenantA.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name=='admin-a')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.name=='admin-b')]").isEmpty());
    }

    @Test
    void memberWithoutPermissionIsForbidden() throws Exception {
        mvc.perform(get("/api/v1/roles")
                        .header("Authorization", "Bearer " + login("$.accessToken"))
                        .header(TENANT_HEADER, tenantA.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("forbidden"));
    }

    @Test
    void nonMemberTenantIsForbidden() throws Exception {
        mvc.perform(get("/api/v1/roles")
                        .header("Authorization", "Bearer " + login("$.accessToken"))
                        .header(TENANT_HEADER, tenantB.toString()))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingTenantHeaderIsABadRequest() throws Exception {
        mvc.perform(get("/api/v1/roles").header("Authorization", "Bearer " + login("$.accessToken")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("tenant_required"));
    }

    @Test
    void malformedTenantHeaderIsABadRequest() throws Exception {
        mvc.perform(get("/api/v1/roles")
                        .header("Authorization", "Bearer " + login("$.accessToken"))
                        .header(TENANT_HEADER, "not-a-uuid"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unauthenticatedRequestIsRejected() throws Exception {
        mvc.perform(get("/api/v1/roles").header(TENANT_HEADER, tenantA.toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void accessTokenStopsWorkingImmediatelyAfterLogout() throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String access = JsonPath.read(body, "$.accessToken");
        String refresh = JsonPath.read(body, "$.refreshToken");

        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk());

        mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refresh + "\"}"))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void permissionsEndpointListsGrantedCodes() throws Exception {
        grantPermissions(tenantA, userId, "identity.role.read");
        mvc.perform(get("/api/v1/me/permissions")
                        .header("Authorization", "Bearer " + login("$.accessToken"))
                        .header(TENANT_HEADER, tenantA.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.permissions.length()").value(1))
                .andExpect(jsonPath("$.permissions[0]").value("identity.role.read"));
    }

    @Test
    void permissionsEndpointNeedsATenant() throws Exception {
        mvc.perform(get("/api/v1/me/permissions")
                        .header("Authorization", "Bearer " + login("$.accessToken")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("tenant_required"));
    }

    private UUID newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject(
                "insert into platform.tenants (slug, name) values (?, ?) returning id", UUID.class, slug, slug);
    }
}