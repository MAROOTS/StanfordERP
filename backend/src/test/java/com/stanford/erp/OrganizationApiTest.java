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
class OrganizationApiTest extends AbstractPostgresTest {

    private static final String PASSWORD = "Correct-Horse-9";
    private static final String[] ALL_ORG_PERMISSIONS = {
            "organization.company.read", "organization.company.manage",
            "organization.structure.read", "organization.structure.manage"};

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    UUID tenantA;
    UUID tenantB;
    String adminA;    // full organization permissions in tenant A
    String adminB;    // full organization permissions in tenant B
    String noPermsA;  // member of tenant A with no permissions

    @BeforeEach
    void setUp() throws Exception {
        tenantA = newTenant();
        tenantB = newTenant();
        adminA = memberToken(tenantA, true);
        adminB = memberToken(tenantB, true);
        noPermsA = memberToken(tenantA, false);
    }

    @Test
    void createCompanyAndList() throws Exception {
        call(post("/api/v1/companies"), adminA, tenantA, company("hq"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("HQ"))
                .andExpect(jsonPath("$.baseCurrency").value("KES"));
        call(get("/api/v1/companies"), adminA, tenantA, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void otherTenantCannotSeeOrUseThisTenantsCompany() throws Exception {
        String id = createCompany(adminA, tenantA, "hq");

        call(get("/api/v1/companies"), adminB, tenantB, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        call(get("/api/v1/companies/" + id), adminB, tenantB, null).andExpect(status().isNotFound());
        call(post("/api/v1/companies/" + id + "/branches"), adminB, tenantB, unit("b1", null))
                .andExpect(status().isNotFound());

        // tenant A's data is untouched
        call(get("/api/v1/companies/" + id + "/branches"), adminA, tenantA, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void memberOfAnotherTenantCannotUseThisTenantHeader() throws Exception {
        call(get("/api/v1/companies"), adminB, tenantA, null).andExpect(status().isForbidden());
    }

    @Test
    void userWithoutPermissionIsForbidden() throws Exception {
        call(get("/api/v1/companies"), noPermsA, tenantA, null)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("forbidden"));
        call(post("/api/v1/companies"), noPermsA, tenantA, company("hq")).andExpect(status().isForbidden());
    }

    @Test
    void duplicateCodeIsAConflict() throws Exception {
        createCompany(adminA, tenantA, "hq");
        call(post("/api/v1/companies"), adminA, tenantA, company("HQ")) // codes are case-insensitive
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("duplicate"));
    }

    @Test
    void updateCompany() throws Exception {
        String id = createCompany(adminA, tenantA, "hq");
        call(put("/api/v1/companies/" + id), adminA, tenantA,
                "{\"name\":\"New Name\",\"legalName\":\"New Name Ltd\",\"timezone\":\"Africa/Nairobi\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("New Name"))
                .andExpect(jsonPath("$.timezone").value("Africa/Nairobi"));
    }

    @Test
    void branchesDepartmentsCostCentresAndWarehouses() throws Exception {
        String companyId = createCompany(adminA, tenantA, "hq");
        String base = "/api/v1/companies/" + companyId;

        String branchBody = call(post(base + "/branches"), adminA, tenantA, unit("nbo", null))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String branchId = JsonPath.read(branchBody, "$.id");

        call(post(base + "/departments"), adminA, tenantA, unit("fin", branchId))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.branchId").value(branchId));
        call(post(base + "/cost-centers"), adminA, tenantA, unit("cc1", null)).andExpect(status().isCreated());
        call(post(base + "/warehouses"), adminA, tenantA,
                "{\"code\":\"wh1\",\"name\":\"Main\",\"branchId\":\"" + branchId + "\",\"address\":\"Mombasa Rd\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.address").value("Mombasa Rd"));

        call(get(base + "/warehouses"), adminA, tenantA, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].branchId").value(branchId));
        call(get(base + "/departments"), adminA, tenantA, null)
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void branchFromAnotherCompanyIsRejectedByTheDatabase() throws Exception {
        String company1 = createCompany(adminA, tenantA, "c1");
        String company2 = createCompany(adminA, tenantA, "c2");
        String branchBody = call(post("/api/v1/companies/" + company1 + "/branches"), adminA, tenantA,
                unit("b1", null)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String branchOfCompany1 = JsonPath.read(branchBody, "$.id");

        call(post("/api/v1/companies/" + company2 + "/departments"), adminA, tenantA,
                unit("d1", branchOfCompany1))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("invalid_reference"));
    }

    @Test
    void invalidInputIsRejected() throws Exception {
        call(post("/api/v1/companies"), adminA, tenantA,
                "{\"code\":\"hq\",\"name\":\"X\",\"baseCurrency\":\"kes\",\"countryCode\":\"KE\"}")
                .andExpect(status().isBadRequest());

        String id = createCompany(adminA, tenantA, "hq");
        call(get("/api/v1/companies/" + id + "/spaceships"), adminA, tenantA, null)
                .andExpect(status().isNotFound());
        // a branch cannot itself have a parent branch
        call(post("/api/v1/companies/" + id + "/branches"), adminA, tenantA,
                unit("b1", UUID.randomUUID().toString())).andExpect(status().isBadRequest());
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

    private String createCompany(String token, UUID tenant, String code) throws Exception {
        String body = call(post("/api/v1/companies"), token, tenant, company(code))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private static String company(String code) {
        return "{\"code\":\"" + code + "\",\"name\":\"" + code + " Ltd\","
                + "\"baseCurrency\":\"KES\",\"countryCode\":\"KE\",\"timezone\":\"Africa/Nairobi\"}";
    }

    private static String unit(String code, String branchId) {
        return "{\"code\":\"" + code + "\",\"name\":\"" + code + " name\",\"branchId\":"
                + (branchId == null ? "null" : "\"" + branchId + "\"") + "}";
    }

    private UUID newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject(
                "insert into platform.tenants (slug, name) values (?, ?) returning id", UUID.class, slug, slug);
    }

    /** Creates a user who is a member of the tenant, optionally with all organization permissions; returns a JWT. */
    private String memberToken(UUID tenant, boolean withPermissions) throws Exception {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        UUID userId = jdbc.queryForObject(
                "insert into identity.users (email, display_name, password_hash) values (?, 'T', ?) returning id",
                UUID.class, email, encoder.encode(PASSWORD));
        asContext(userId, tenant, () -> jdbc.update(
                "insert into identity.tenant_memberships (tenant_id, user_id) values (?, ?)", tenant, userId));
        if (withPermissions) {
            grantPermissions(tenant, userId, ALL_ORG_PERMISSIONS);
        }
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }
}