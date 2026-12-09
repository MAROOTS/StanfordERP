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
class InventoryApiTest extends AbstractPostgresTest {

    private static final String PASSWORD = "Correct-Horse-9";
    private static final String[] ADMIN = {
            "organization.company.read", "organization.company.manage",
            "inventory.product.read", "inventory.product.manage", "platform.audit.read"};
    private static final String[] READER = {"organization.company.read", "inventory.product.read"};

    record Actor(UUID userId, String token) {}

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    UUID tenantA;
    UUID tenantB;
    Actor adminA;
    Actor readerA;
    Actor adminB;
    String company1;   // tenant A
    String company2;   // tenant A
    String companyB;   // tenant B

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
    void unitsOfMeasureHaveAnEditableNameAndAStaleVersionIsRefused() throws Exception {
        String body = call(post("/api/v1/units-of-measure"), adminA, tenantA, unitJson("pcs", "Piece", 0))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("PCS"))
                .andExpect(jsonPath("$.decimalPlaces").value(0))
                .andExpect(jsonPath("$.version").value(0))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");

        call(post("/api/v1/units-of-measure"), adminA, tenantA, unitJson("PCS", "Again", 0))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("duplicate"));
        call(post("/api/v1/units-of-measure"), adminA, tenantA, unitJson("X", "Too precise", 9))
                .andExpect(status().isBadRequest());

        call(put("/api/v1/units-of-measure/" + id), adminA, tenantA, uomUpdateJson("Pieces", "ACTIVE", 0))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Pieces"))
                .andExpect(jsonPath("$.version").value(1));
        call(put("/api/v1/units-of-measure/" + id), adminA, tenantA, uomUpdateJson("Stale", "ACTIVE", 0))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("stale_version"));
        call(put("/api/v1/units-of-measure/" + id), adminA, tenantA, uomUpdateJson("Pieces", "ARCHIVED", 1))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ARCHIVED"));
    }

    @Test
    void commonUnitsAreAddedOnceAndNeverDuplicated() throws Exception {
        call(post("/api/v1/units-of-measure/defaults"), adminA, tenantA, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.created").value(7));
        call(post("/api/v1/units-of-measure/defaults"), adminA, tenantA, null)
                .andExpect(jsonPath("$.created").value(0));
        call(get("/api/v1/units-of-measure"), adminA, tenantA, null)
                .andExpect(jsonPath("$.length()").value(7))
                .andExpect(jsonPath("$[?(@.code=='KG')].decimalPlaces").value(3));
    }

    @Test
    void readersCanViewButNotChange() throws Exception {
        createUnit(adminA, tenantA, "PCS", "Piece", 0);
        call(get("/api/v1/units-of-measure"), readerA, tenantA, null).andExpect(status().isOk());
        call(get("/api/v1/companies/" + company1 + "/products"), readerA, tenantA, null).andExpect(status().isOk());

        call(post("/api/v1/units-of-measure"), readerA, tenantA, unitJson("KG", "Kilogram", 3))
                .andExpect(status().isForbidden());
        call(post("/api/v1/units-of-measure/defaults"), readerA, tenantA, null).andExpect(status().isForbidden());
        call(post("/api/v1/companies/" + company1 + "/product-categories"), readerA, tenantA, "{\"name\":\"X\"}")
                .andExpect(status().isForbidden());
    }

    @Test
    void categoriesBelongToACompany() throws Exception {
        call(post("/api/v1/companies/" + company1 + "/product-categories"), adminA, tenantA, "{\"name\":\"Hardware\"}")
                .andExpect(status().isCreated());
        call(post("/api/v1/companies/" + company1 + "/product-categories"), adminA, tenantA, "{\"name\":\"hardware\"}")
                .andExpect(status().isConflict());                                  // names are case-insensitive
        call(post("/api/v1/companies/" + company2 + "/product-categories"), adminA, tenantA, "{\"name\":\"Hardware\"}")
                .andExpect(status().isCreated());                                   // but only per company

        call(get("/api/v1/companies/" + company1 + "/product-categories"), adminA, tenantA, null)
                .andExpect(jsonPath("$.length()").value(1));
        call(get("/api/v1/companies/" + companyB + "/product-categories"), adminA, tenantA, null)
                .andExpect(status().isNotFound());                                  // another tenant's company
    }

    @Test
    void productLifecycleWithOptimisticLockingAndArchiving() throws Exception {
        String unit = createUnit(adminA, tenantA, "PCS", "Piece", 0);

        String body = call(post("/api/v1/companies/" + company1 + "/products"), adminA, tenantA,
                productJson("bolt-1", "Hex bolt", unit, null, "GOODS", "NONE"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sku").value("BOLT-1"))
                .andExpect(jsonPath("$.uomCode").value("PCS"))
                .andExpect(jsonPath("$.version").value(0))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");

        call(post("/api/v1/companies/" + company1 + "/products"), adminA, tenantA,
                productJson("BOLT-1", "Duplicate", unit, null, "GOODS", "NONE"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("duplicate"));
        call(post("/api/v1/companies/" + company2 + "/products"), adminA, tenantA,
                productJson("BOLT-1", "Same SKU, other company", unit, null, "GOODS", "NONE"))
                .andExpect(status().isCreated());

        call(put("/api/v1/companies/" + company1 + "/products/" + id), adminA, tenantA,
                productUpdateJson("Hex bolt M8", null, "ACTIVE", 0))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Hex bolt M8"))
                .andExpect(jsonPath("$.version").value(1));
        call(put("/api/v1/companies/" + company1 + "/products/" + id), adminA, tenantA,
                productUpdateJson("Stale edit", null, "ACTIVE", 0))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("stale_version"));

        call(put("/api/v1/companies/" + company1 + "/products/" + id), adminA, tenantA,
                productUpdateJson("Hex bolt M8", null, "ARCHIVED", 1)).andExpect(status().isOk());
        call(get("/api/v1/companies/" + company1 + "/products"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(0));                  // active only by default
        call(get("/api/v1/companies/" + company1 + "/products?status=ARCHIVED"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1));
        call(get("/api/v1/companies/" + company1 + "/products?status=ALL"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1));
        call(get("/api/v1/companies/" + company1 + "/products?status=NOPE"), adminA, tenantA, null)
                .andExpect(status().isBadRequest());
    }

    @Test
    void searchFiltersAndPaging() throws Exception {
        String unit = createUnit(adminA, tenantA, "PCS", "Piece", 0);
        String category = createCategory(adminA, tenantA, company1, "Gizmos");
        createProduct(adminA, tenantA, company1, "A-1", "Widget", unit, category);
        createProduct(adminA, tenantA, company1, "A-2", "Gadget", unit, null);
        createProduct(adminA, tenantA, company1, "A-3", "Widget Pro", unit, null);
        String base = "/api/v1/companies/" + company1 + "/products";

        call(get(base + "?q=widget"), adminA, tenantA, null).andExpect(jsonPath("$.items.length()").value(2));
        call(get(base + "?q=a-2"), adminA, tenantA, null).andExpect(jsonPath("$.items[0].name").value("Gadget"));
        call(get(base + "?q=%25"), adminA, tenantA, null).andExpect(jsonPath("$.items.length()").value(0)); // a literal %
        call(get(base + "?categoryId=" + category), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].categoryName").value("Gizmos"));

        call(get(base + "?size=2&page=0"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.items[0].sku").value("A-1"));
        call(get(base + "?size=2&page=1"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.hasMore").value(false));
        call(get(base + "?size=500"), adminA, tenantA, null).andExpect(jsonPath("$.size").value(100));
    }

    @Test
    void businessRulesAreEnforced() throws Exception {
        String unit = createUnit(adminA, tenantA, "PCS", "Piece", 0);
        String archivedUnit = createUnit(adminA, tenantA, "OLD", "Old unit", 0);
        call(put("/api/v1/units-of-measure/" + archivedUnit), adminA, tenantA, uomUpdateJson("Old unit", "ARCHIVED", 0))
                .andExpect(status().isOk());
        String category = createCategory(adminA, tenantA, company1, "Hardware");
        String path = "/api/v1/companies/" + company2 + "/products";

        call(post(path), adminA, tenantA, productJson("S-1", "Consulting", unit, null, "SERVICE", "BATCH"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_tracking"));
        call(post(path), adminA, tenantA, productJson("S-2", "X", archivedUnit, null, "GOODS", "NONE"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unit_archived"));
        call(post(path), adminA, tenantA, productJson("S-3", "X", UUID.randomUUID().toString(), null, "GOODS", "NONE"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unknown_unit"));
        call(post(path), adminA, tenantA, productJson("bad sku!", "X", unit, null, "GOODS", "NONE"))
                .andExpect(status().isBadRequest());
        call(post(path), adminA, tenantA, productJson("S-4", "X", unit, category, "GOODS", "NONE"))   // company 1's category
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void inventoryIsTenantIsolated() throws Exception {
        String unit = createUnit(adminA, tenantA, "PCS", "Piece", 0);
        createProduct(adminA, tenantA, company1, "A-1", "Widget", unit, null);

        call(get("/api/v1/units-of-measure"), adminB, tenantB, null).andExpect(jsonPath("$.length()").value(0));
        call(get("/api/v1/companies/" + company1 + "/products"), adminB, tenantB, null).andExpect(status().isNotFound());
        call(post("/api/v1/companies/" + companyB + "/products"), adminB, tenantB,
                productJson("B-1", "Uses A's unit", unit, null, "GOODS", "NONE"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unknown_unit"));
    }

    @Test
    void changesAreAudited() throws Exception {
        String unit = createUnit(adminA, tenantA, "PCS", "Piece", 0);
        createProduct(adminA, tenantA, company1, "A-1", "Widget", unit, null);

        call(get("/api/v1/audit-events?entityType=product"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].action").value("product.created"))
                .andExpect(jsonPath("$.items[0].companyId").value(company1))
                .andExpect(jsonPath("$.items[0].summary.after.sku").value("A-1"));
        call(get("/api/v1/audit-events?entityType=uom"), adminA, tenantA, null)
                .andExpect(jsonPath("$.items[0].action").value("uom.created"));
    }

    // ---------------- helpers ----------------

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

    private String createUnit(Actor actor, UUID tenant, String code, String name, int decimals) throws Exception {
        return idOf(call(post("/api/v1/units-of-measure"), actor, tenant, unitJson(code, name, decimals)));
    }

    private String createCategory(Actor actor, UUID tenant, String companyId, String name) throws Exception {
        return idOf(call(post("/api/v1/companies/" + companyId + "/product-categories"), actor, tenant,
                "{\"name\":\"" + name + "\"}"));
    }

    private String createProduct(Actor actor, UUID tenant, String companyId, String sku, String name, String unitId,
                                 String categoryId) throws Exception {
        return idOf(call(post("/api/v1/companies/" + companyId + "/products"), actor, tenant,
                productJson(sku, name, unitId, categoryId, "GOODS", "NONE")));
    }

    private static String unitJson(String code, String name, int decimals) {
        return "{\"code\":\"" + code + "\",\"name\":\"" + name + "\",\"decimalPlaces\":" + decimals + "}";
    }

    private static String uomUpdateJson(String name, String status, long version) {
        return "{\"name\":\"" + name + "\",\"status\":\"" + status + "\",\"version\":" + version + "}";
    }

    private static String productJson(String sku, String name, String unitId, String categoryId, String kind, String tracking) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\",\"description\":null,\"categoryId\":"
                + (categoryId == null ? "null" : "\"" + categoryId + "\"") + ",\"baseUomId\":\"" + unitId
                + "\",\"kind\":\"" + kind + "\",\"tracking\":\"" + tracking + "\"}";
    }

    private static String productUpdateJson(String name, String categoryId, String status, long version) {
        return "{\"name\":\"" + name + "\",\"description\":null,\"categoryId\":"
                + (categoryId == null ? "null" : "\"" + categoryId + "\"") + ",\"status\":\"" + status
                + "\",\"version\":" + version + "}";
    }

    private UUID newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject("insert into platform.tenants (slug, name) values (?, ?) returning id", UUID.class, slug, slug);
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