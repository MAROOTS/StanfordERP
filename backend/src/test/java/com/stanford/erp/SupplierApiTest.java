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
class SupplierApiTest extends AbstractPostgresTest {

    private static final String PASSWORD = "Correct-Horse-9";
    private static final String[] ADMIN = {
            "organization.company.read", "organization.company.manage",
            "procurement.supplier.read", "procurement.supplier.manage", "platform.audit.read"};
    private static final String[] READER = {"organization.company.read", "procurement.supplier.read"};

    record Actor(UUID userId, String token) {}

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    UUID tenantA;
    UUID tenantB;
    Actor adminA;
    Actor readerA;
    Actor adminB;
    String company1;
    String company2;
    String companyB;

    @BeforeEach
    void setUp() throws Exception {
        tenantA = newTenant();
        tenantB = newTenant();
        adminA = member(tenantA, ADMIN);
        readerA = member(tenantA, READER);
        adminB = member(tenantB, ADMIN);
        company1 = createCompany(adminA, tenantA, "c1");
        company2 = createCompany(adminA, tenantA, "c2");
        companyB = createCompany(adminB, tenantB, "cb");
    }

    @Test
    void createUppercasesTheCodeAndKeepsOptionalFields() throws Exception {
        call(post(path(company1)), adminA, tenantA, supplierJson("acme", "Acme Supplies", "buyer@acme.test",
                "+254 700 000 000", "a123456789b", "Industrial Area", 30, "kes"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("ACME"))
                .andExpect(jsonPath("$.email").value("buyer@acme.test"))
                .andExpect(jsonPath("$.taxPin").value("A123456789B"))
                .andExpect(jsonPath("$.paymentTermsDays").value(30))
                .andExpect(jsonPath("$.currency").value("KES"))
                .andExpect(jsonPath("$.version").value(0));
    }

    @Test
    void codeIsUniquePerCompanyAndCanBeRepeatedInAnother() throws Exception {
        call(post(path(company1)), adminA, tenantA, supplierJson("ACME", "Acme", null, null, null, null, 0, null))
                .andExpect(status().isCreated());
        call(post(path(company1)), adminA, tenantA, supplierJson("acme", "Again", null, null, null, null, 0, null))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("duplicate"));
        call(post(path(company2)), adminA, tenantA, supplierJson("ACME", "Other company", null, null, null, null, 0, null))
                .andExpect(status().isCreated());
    }

    @Test
    void editsUseTheVersionAndArchivedSuppliersLeaveTheDefaultList() throws Exception {
        String body = call(post(path(company1)), adminA, tenantA,
                supplierJson("ACME", "Acme", null, null, null, null, 14, null))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");

        call(put(path(company1) + "/" + id), adminA, tenantA,
                updateJson("Acme Ltd", "accounts@acme.test", null, null, null, 21, null, "ACTIVE", 0))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Acme Ltd"))
                .andExpect(jsonPath("$.code").value("ACME"))
                .andExpect(jsonPath("$.paymentTermsDays").value(21))
                .andExpect(jsonPath("$.version").value(1));
        call(put(path(company1) + "/" + id), adminA, tenantA,
                updateJson("Stale", null, null, null, null, 21, null, "ACTIVE", 0))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("stale_version"));

        call(put(path(company1) + "/" + id), adminA, tenantA,
                updateJson("Acme Ltd", "accounts@acme.test", null, null, null, 21, null, "ARCHIVED", 1))
                .andExpect(status().isOk());
        call(get(path(company1)), adminA, tenantA, null).andExpect(jsonPath("$.items.length()").value(0));
        call(get(path(company1) + "?status=ARCHIVED"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1));
        call(get(path(company1) + "?status=NOPE"), adminA, tenantA, null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_status"));
    }

    @Test
    void searchFiltersAndPaging() throws Exception {
        create(company1, "A-1", "Alpha Hardware", "A123456789B");
        create(company1, "A-2", "Beta Timber", null);
        create(company1, "A-3", "Alpha Electrical", null);

        call(get(path(company1) + "?q=alpha"), adminA, tenantA, null).andExpect(jsonPath("$.items.length()").value(2));
        call(get(path(company1) + "?q=a123456789b"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items[0].code").value("A-1"));
        call(get(path(company1) + "?q=%25"), adminA, tenantA, null).andExpect(jsonPath("$.items.length()").value(0));

        call(get(path(company1) + "?size=2&page=0"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.hasMore").value(true));
        call(get(path(company1) + "?size=2&page=1"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.hasMore").value(false));
        call(get(path(company1) + "?size=500"), adminA, tenantA, null).andExpect(jsonPath("$.size").value(100));
    }

    @Test
    void badContactDetailsAreRejected() throws Exception {
        String base = path(company1);
        call(post(base), adminA, tenantA, supplierJson("BAD1", "X", "not-an-email", null, null, null, 0, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_email"));
        call(post(base), adminA, tenantA, supplierJson("BAD2", "X", null, "call me", null, null, 0, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_phone"));
        call(post(base), adminA, tenantA, supplierJson("BAD3", "X", null, null, "12", null, 0, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_tax_pin"));
        call(post(base), adminA, tenantA, supplierJson("BAD4", "X", null, null, null, null, 0, "KSHS"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_currency"));
        call(post(base), adminA, tenantA, supplierJson("BAD5", "X", null, null, null, null, 400, null))
                .andExpect(status().isBadRequest());
        call(post(base), adminA, tenantA, supplierJson("bad code", "X", null, null, null, null, 0, null))
                .andExpect(status().isBadRequest());
    }

    @Test
    void readersCanViewButNotChange() throws Exception {
        call(get(path(company1)), readerA, tenantA, null).andExpect(status().isOk());
        call(post(path(company1)), readerA, tenantA, supplierJson("ACME", "Acme", null, null, null, null, 0, null))
                .andExpect(status().isForbidden());
    }

    @Test
    void suppliersAreTenantIsolated() throws Exception {
        create(company1, "ACME", "Acme", null);
        call(get(path(company1)), adminB, tenantB, null).andExpect(status().isNotFound());
        call(get(path(companyB)), adminB, tenantB, null).andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void changesAreAudited() throws Exception {
        create(company1, "ACME", "Acme Supplies", null);
        call(get("/api/v1/audit-events?entityType=supplier"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].action").value("supplier.created"))
                .andExpect(jsonPath("$.items[0].companyId").value(company1))
                .andExpect(jsonPath("$.items[0].summary.after.code").value("ACME"));
    }

    private String path(String companyId) {
        return "/api/v1/companies/" + companyId + "/suppliers";
    }

    private void create(String companyId, String code, String name, String taxPin) throws Exception {
        call(post(path(companyId)), adminA, tenantA, supplierJson(code, name, null, null, taxPin, null, 0, null))
                .andExpect(status().isCreated());
    }

    private ResultActions call(MockHttpServletRequestBuilder builder, Actor actor, UUID tenant, String json) throws Exception {
        builder.header("Authorization", "Bearer " + actor.token()).header("X-Tenant-Id", tenant.toString());
        if (json != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mvc.perform(builder);
    }

    private String idOf(ResultActions result) throws Exception {
        return JsonPath.read(result.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private String createCompany(Actor actor, UUID tenant, String code) throws Exception {
        return idOf(call(post("/api/v1/companies"), actor, tenant, "{\"code\":\"" + code + "\",\"name\":\"" + code
                + " Ltd\",\"baseCurrency\":\"KES\",\"countryCode\":\"KE\",\"timezone\":\"Africa/Nairobi\"}"));
    }

    private static String supplierJson(String code, String name, String email, String phone, String taxPin,
                                       String address, int terms, String currency) {
        return "{\"code\":\"" + code + "\",\"name\":\"" + name + "\""
                + ",\"email\":" + json(email) + ",\"phone\":" + json(phone) + ",\"taxPin\":" + json(taxPin)
                + ",\"address\":" + json(address) + ",\"paymentTermsDays\":" + terms
                + ",\"currency\":" + json(currency) + "}";
    }

    private static String updateJson(String name, String email, String phone, String taxPin, String address,
                                     int terms, String currency, String status, long version) {
        return "{\"name\":\"" + name + "\",\"email\":" + json(email) + ",\"phone\":" + json(phone)
                + ",\"taxPin\":" + json(taxPin) + ",\"address\":" + json(address)
                + ",\"paymentTermsDays\":" + terms + ",\"currency\":" + json(currency)
                + ",\"status\":\"" + status + "\",\"version\":" + version + "}";
    }

    private static String json(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private UUID newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject(
                "insert into platform.tenants (slug, name) values (?, ?) returning id", UUID.class, slug, slug);
    }

    private Actor member(UUID tenant, String... permissions) throws Exception {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        UUID userId = jdbc.queryForObject(
                "insert into identity.users (email, display_name, password_hash) values (?, 'Test User', ?) returning id",
                UUID.class, email, encoder.encode(PASSWORD));
        asContext(userId, tenant, () -> jdbc.update(
                "insert into identity.tenant_memberships (tenant_id, user_id) values (?, ?)", tenant, userId));
        grantPermissions(tenant, userId, permissions);
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return new Actor(userId, JsonPath.read(body, "$.accessToken"));
    }
}