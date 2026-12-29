package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** One tenant with a company, two warehouses, two units and a few products. Subclasses add @AutoConfigureMockMvc. */
abstract class StockTestSupport extends AbstractPostgresTest {

    static final String PASSWORD = "Correct-Horse-9";
    static final String[] ADMIN = {
            "organization.company.read", "organization.company.manage",
            "organization.structure.read", "organization.structure.manage",
            "inventory.product.read", "inventory.product.manage",
            "inventory.stock.read", "inventory.stock.post", "inventory.stock.adjust",
            "inventory.cost.read", "inventory.cost.adjust", "platform.audit.read"};

    record Actor(UUID userId, String token) {}

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    UUID tenantA;
    UUID tenantB;
    Actor admin;
    Actor adminB;
    String company1;
    String company2;
    String companyB;
    String w1;
    String w2;
    String wOther;      // a warehouse of company 2
    String pcs;         // 0 decimals
    String kg;          // 3 decimals
    String widget;      // goods in PCS
    String flour;       // goods in KG
    String service;
    String tracked;     // tracked by batch

    @BeforeEach
    void setUpFixtures() throws Exception {
        tenantA = newTenant();
        tenantB = newTenant();
        admin = member(tenantA, ADMIN);
        adminB = member(tenantB, ADMIN);
        company1 = createCompany(admin, tenantA, "c1");
        company2 = createCompany(admin, tenantA, "c2");
        companyB = createCompany(adminB, tenantB, "cb");
        w1 = createWarehouse(company1, "W1");
        w2 = createWarehouse(company1, "W2");
        wOther = createWarehouse(company2, "WX");
        pcs = idOf(call(post("/api/v1/units-of-measure"), admin, tenantA, "{\"code\":\"PCS\",\"name\":\"Piece\",\"decimalPlaces\":0}"));
        kg = idOf(call(post("/api/v1/units-of-measure"), admin, tenantA, "{\"code\":\"KG\",\"name\":\"Kilogram\",\"decimalPlaces\":3}"));
        widget = createProduct("WID-1", "Widget", pcs, "GOODS", "NONE");
        flour = createProduct("FLR-1", "Flour", kg, "GOODS", "NONE");
        service = createProduct("SVC-1", "Consulting", pcs, "SERVICE", "NONE");
        tracked = createProduct("TRK-1", "Tracked", pcs, "GOODS", "BATCH");
    }

    // ---------------- requests ----------------

    ResultActions call(MockHttpServletRequestBuilder builder, Actor actor, UUID tenant, String json) throws Exception {
        builder.header("Authorization", "Bearer " + actor.token()).header("X-Tenant-Id", tenant.toString());
        if (json != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mvc.perform(builder);
    }

    String idOf(ResultActions result) throws Exception {
        return JsonPath.read(result.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    String stock(String companyId, String path) {
        return "/api/v1/companies/" + companyId + "/stock/" + path;
    }

    static String move(String productId, String warehouseId, String quantity, String note, String key) {
        return "{\"productId\":\"" + productId + "\",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":\"" + quantity
                + "\",\"note\":" + (note == null ? "null" : "\"" + note + "\"")
                + ",\"idempotencyKey\":" + (key == null ? "null" : "\"" + key + "\"") + "}";
    }

    /** Stock coming in at 10.00 each. */
    static String arrive(String productId, String warehouseId, String quantity, String note, String key) {
        return costing(move(productId, warehouseId, quantity, note, key), "10");
    }

    static String costing(String movement, String unitCost) {
        return movement.replace("}", ",\"unitCost\":\"" + unitCost + "\"}");
    }

    /** Adds batches or serial numbers to a movement or a document line. Each is "code", "code/quantity" or "code/quantity/expiry". */
    static String withLots(String json, String... lots) {
        List<String> parts = new ArrayList<>();
        for (String lot : lots) {
            String[] p = lot.split("/");
            parts.add("{\"code\":\"" + p[0] + "\"" + (p.length > 1 ? ",\"quantity\":\"" + p[1] + "\"" : "")
                    + (p.length > 2 ? ",\"expiresOn\":\"" + p[2] + "\"" : "") + "}");
        }
        return json.substring(0, json.length() - 1) + ",\"lots\":[" + String.join(",", parts) + "]}";
    }

    /** A date where the company is, so many days from now. */
    static LocalDate day(int fromToday) {
        return LocalDate.now(ZoneId.of("Africa/Nairobi")).plusDays(fromToday);
    }

    void receiveLots(String productId, String warehouseId, String quantity, String... lots) throws Exception {
        call(post(stock(company1, "receipts")), admin, tenantA, withLots(arrive(productId, warehouseId, quantity, null, null), lots))
                .andExpect(status().isCreated());
    }

    /** The batches or serial numbers in a warehouse, as "code/quantity", soonest to expire first. */
    List<String> inStock(String productId, String warehouseId) throws Exception {
        String body = call(get(stock(company1, "lots/choices") + "?warehouseId=" + warehouseId + "&productId=" + productId), admin, tenantA, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> found = JsonPath.read(body, "$");
        return found.stream().map(l -> l.get("code") + "/" + l.get("onHand")).toList();
    }

    static ResultActions refused(ResultActions result, int status, String error) throws Exception {
        return result.andExpect(status().is(status)).andExpect(jsonPath("$.error").value(error));
    }

    static String transferJson(String productId, String from, String to, String quantity, String key) {
        return "{\"productId\":\"" + productId + "\",\"fromWarehouseId\":\"" + from + "\",\"toWarehouseId\":\"" + to
                + "\",\"quantity\":\"" + quantity + "\",\"note\":null,\"idempotencyKey\":"
                + (key == null ? "null" : "\"" + key + "\"") + "}";
    }

    /** Receives stock and insists it was accepted. */
    void receive(String productId, String warehouseId, String quantity) throws Exception {
        call(post(stock(company1, "receipts")), admin, tenantA, arrive(productId, warehouseId, quantity, null, null))
                .andExpect(status().isCreated());
    }

    /** The on-hand text for one product in one warehouse, or "none" if it has never held stock. */
    String onHand(String productId, String warehouseId) throws Exception {
        String body = call(get(stock(company1, "balances") + "?includeZero=true&warehouseId=" + warehouseId + "&size=100"),
                admin, tenantA, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> found = JsonPath.read(body, "$.items[?(@.productId=='" + productId + "')].onHand");
        return found.isEmpty() ? "none" : found.get(0);
    }

    ResultActions valuation(String path) throws Exception {
        return call(get(stock(company1, "valuation" + path)), admin, tenantA, null).andExpect(status().isOk());
    }

    /** What the company holds of a product and what it is worth, with both ledgers in agreement. */
    void expectValue(String productId, String quantity, String unitCost, String value) throws Exception {
        String body = valuation("?size=100").andReturn().getResponse().getContentAsString();
        String row = "$.items[?(@.productId=='" + productId + "')]";
        assertThat(JsonPath.<List<String>>read(body, row + ".quantity")).containsExactly(quantity);
        assertThat(JsonPath.<List<String>>read(body, row + ".unitCost")).containsExactly(unitCost);
        assertThat(JsonPath.<List<String>>read(body, row + ".value")).containsExactly(value);
        expectValuesConsistent();
    }

    void expectValuesConsistent() throws Exception {
        valuation("/reconciliation").andExpect(jsonPath("$.consistent").value(true));
    }

    // ---------------- parallel requests ----------------

    /** Starts every job at the same moment and returns the status each one got. */
    List<Integer> inParallel(List<Callable<Integer>> jobs) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(jobs.size());
        try {
            CountDownLatch ready = new CountDownLatch(jobs.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> job : jobs) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return job.call();
                }));
            }
            ready.await();
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futures) {
                statuses.add(f.get(120, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    static long count(List<Integer> statuses, int code) {
        return statuses.stream().filter(s -> s == code).count();
    }

    // ---------------- fixtures ----------------

    private String createCompany(Actor actor, UUID tenant, String code) throws Exception {
        return idOf(call(post("/api/v1/companies"), actor, tenant, "{\"code\":\"" + code + "\",\"name\":\"" + code
                + " Ltd\",\"baseCurrency\":\"KES\",\"countryCode\":\"KE\",\"timezone\":\"Africa/Nairobi\"}"));
    }

    private String createWarehouse(String companyId, String code) throws Exception {
        return idOf(call(post("/api/v1/companies/" + companyId + "/warehouses"), admin, tenantA,
                "{\"code\":\"" + code + "\",\"name\":\"" + code + " store\"}"));
    }

    String createProduct(String sku, String name, String unitId, String kind, String tracking) throws Exception {
        return idOf(call(post("/api/v1/companies/" + company1 + "/products"), admin, tenantA,
                "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\",\"description\":null,\"categoryId\":null,\"baseUomId\":\""
                        + unitId + "\",\"kind\":\"" + kind + "\",\"tracking\":\"" + tracking + "\"}"));
    }

    UUID newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject("insert into platform.tenants (slug, name) values (?, ?) returning id", UUID.class, slug, slug);
    }

    Actor member(UUID tenant, String... permissions) throws Exception {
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