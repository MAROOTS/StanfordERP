package com.stanford.erp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@AutoConfigureMockMvc
class AuditApiTest extends AbstractPostgresTest {

    private static final String PASSWORD = "Correct-Horse-9";
    private static final String[] ORG = {
            "organization.company.read", "organization.company.manage",
            "organization.structure.read", "organization.structure.manage"};

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    UUID tenantA;
    UUID tenantB;
    String adminA;      // organization + audit.read in tenant A
    String adminB;      // organization + audit.read in tenant B
    String orgOnlyA;    // organization permissions but NOT audit.read

    @BeforeEach
    void setUp() throws Exception {
        tenantA = newTenant();
        tenantB = newTenant();
        adminA = memberToken(tenantA, concat(ORG, "platform.audit.read"));
        adminB = memberToken(tenantB, concat(ORG, "platform.audit.read"));
        orgOnlyA = memberToken(tenantA, ORG);
    }

    @Test
    void creatingACompanyWritesAnAuditEventWithTheRequestId() throws Exception {
        String id = createCompany(adminA, tenantA, "hq", "test-request-0001");

        call(get("/api/v1/audit-events"), adminA, tenantA, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].action").value("company.created"))
                .andExpect(jsonPath("$.items[0].entityType").value("company"))
                .andExpect(jsonPath("$.items[0].entityId").value(id))
                .andExpect(jsonPath("$.items[0].requestId").value("test-request-0001"))
                .andExpect(jsonPath("$.items[0].source").value("API"))
                .andExpect(jsonPath("$.items[0].actorId").isNotEmpty())
                .andExpect(jsonPath("$.items[0].summary.after.code").value("HQ"));
    }

    @Test
    void updatingACompanyRecordsBeforeAndAfter() throws Exception {
        String id = createCompany(adminA, tenantA, "hq", null);
        call(put("/api/v1/companies/" + id), adminA, tenantA,
                "{\"name\":\"New Name\",\"legalName\":null,\"timezone\":\"Africa/Nairobi\"}")
                .andExpect(status().isOk());

        call(get("/api/v1/audit-events?entityType=company"), adminA, tenantA, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].action").value("company.updated"))   // newest first
                .andExpect(jsonPath("$.items[0].summary.before.name").value("hq Ltd"))
                .andExpect(jsonPath("$.items[0].summary.after.name").value("New Name"));
    }

    @Test
    void structureChangesAreAuditedAgainstTheirCompany() throws Exception {
        String companyId = createCompany(adminA, tenantA, "hq", null);
        call(post("/api/v1/companies/" + companyId + "/branches"), adminA, tenantA,
                "{\"code\":\"nbo\",\"name\":\"Nairobi\"}").andExpect(status().isCreated());

        call(get("/api/v1/audit-events?entityType=branch"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].action").value("branch.created"))
                .andExpect(jsonPath("$.items[0].companyId").value(companyId));
    }

    @Test
    void aFailedChangeLeavesNoAuditEvent() throws Exception {
        createCompany(adminA, tenantA, "hq", null);
        call(post("/api/v1/companies"), adminA, tenantA, company("hq")) // duplicate -> 409, rolled back
                .andExpect(status().isConflict());

        call(get("/api/v1/audit-events"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void otherTenantsCannotSeeThisTenantsTrail() throws Exception {
        createCompany(adminA, tenantA, "hq", null);
        call(get("/api/v1/audit-events"), adminB, tenantB, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void readingTheTrailNeedsItsOwnPermission() throws Exception {
        call(get("/api/v1/audit-events"), orgOnlyA, tenantA, null)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("forbidden"));
    }

    @Test
    void resultsArePaged() throws Exception {
        createCompany(adminA, tenantA, "c1", null);
        createCompany(adminA, tenantA, "c2", null);
        createCompany(adminA, tenantA, "c3", null);

        call(get("/api/v1/audit-events?size=2&page=0"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.hasMore").value(true));
        call(get("/api/v1/audit-events?size=2&page=1"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.hasMore").value(false));
        call(get("/api/v1/audit-events?entityType=branch"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    // ---- helpers ----

    private ResultActions call(MockHttpServletRequestBuilder builder, String token, UUID tenant, String json)
            throws Exception {
        builder.header("Authorization", "Bearer " + token).header("X-Tenant-Id", tenant.toString());
        if (json != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mvc.perform(builder);
    }

    private String createCompany(String token, UUID tenant, String code, String requestId) throws Exception {
        MockHttpServletRequestBuilder req = post("/api/v1/companies");
        if (requestId != null) {
            req.header("X-Request-Id", requestId);
        }
        String body = call(req, token, tenant, company(code))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private static String company(String code) {
        return "{\"code\":\"" + code + "\",\"name\":\"" + code + " Ltd\","
                + "\"baseCurrency\":\"KES\",\"countryCode\":\"KE\",\"timezone\":\"Africa/Nairobi\"}";
    }

    private static String[] concat(String[] base, String extra) {
        String[] all = java.util.Arrays.copyOf(base, base.length + 1);
        all[base.length] = extra;
        return all;
    }

    private UUID newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject(
                "insert into platform.tenants (slug, name) values (?, ?) returning id", UUID.class, slug, slug);
    }

    private String memberToken(UUID tenant, String... permissions) throws Exception {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        UUID userId = jdbc.queryForObject(
                "insert into identity.users (email, display_name, password_hash) values (?, 'T', ?) returning id",
                UUID.class, email, encoder.encode(PASSWORD));
        asContext(userId, tenant, () -> jdbc.update(
                "insert into identity.tenant_memberships (tenant_id, user_id) values (?, ?)", tenant, userId));
        grantPermissions(tenant, userId, permissions);
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }
}