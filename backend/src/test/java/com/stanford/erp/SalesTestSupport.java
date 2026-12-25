package com.stanford.erp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.web.servlet.ResultActions;

/** The stock fixtures plus a seller, and a customer whose price list sells widgets at 25.00. */
abstract class SalesTestSupport extends StockTestSupport {

    static final String[] SELLER = {"organization.company.read", "sales.customer.read", "sales.customer.manage",
            "sales.price.read", "sales.price.manage", "sales.order.read", "sales.order.manage", "sales.shipment.post"};

    Actor seller;
    String retail;      // a KES price list
    String customer;

    @BeforeEach
    void setUpSales() throws Exception {
        seller = member(tenantA, SELLER);
        retail = createPriceList("RETAIL", "KES");
        setPrice(retail, widget, "25").andExpect(status().isNoContent());
        customer = idOf(call(post(api("customers")), seller, tenantA, customerJson("CUST", null, retail)));
    }

    String api(String path) {
        return "/api/v1/companies/" + company1 + "/" + path;
    }

    static String quoted(String s) {
        return s == null ? "null" : "\"" + s + "\"";
    }

    String createPriceList(String code, String currency) throws Exception {
        return idOf(call(post(api("price-lists")), seller, tenantA,
                "{\"code\":\"" + code + "\",\"name\":\"" + code + "\",\"currency\":\"" + currency + "\"}"));
    }

    ResultActions setPrice(String list, String product, String price) throws Exception {
        return call(put(api("price-lists/" + list + "/prices/" + product)), seller, tenantA, "{\"unitPrice\":\"" + price + "\"}");
    }

    static String customerJson(String code, String currency, String priceList) {
        return "{\"code\":\"" + code + "\",\"name\":\"" + code + " Ltd\",\"billingAddress\":\"1 Main St\",\"paymentTermsDays\":30,"
                + "\"currency\":" + quoted(currency) + ",\"priceListId\":" + quoted(priceList) + "}";
    }

    /** price null leaves it to the price list. */
    static String line(String product, String quantity, String price, String tax) {
        return "{\"productId\":\"" + product + "\",\"quantity\":\"" + quantity + "\",\"unitPrice\":" + quoted(price)
                + ",\"taxPercent\":\"" + tax + "\"}";
    }

    static String key() {
        return "\"idempotencyKey\":\"" + UUID.randomUUID() + "\"";
    }

    String orderJson(String extra, String... lines) {
        return "{\"customerId\":\"" + customer + "\",\"warehouseId\":\"" + w1 + "\"," + extra + ",\"lines\":["
                + String.join(",", lines) + "]}";
    }

    String draft(String... lines) throws Exception {
        return idOf(call(post(api("sales-orders")), seller, tenantA, orderJson(key(), lines)));
    }

    String widgets(String quantity) throws Exception {
        return draft(line(widget, quantity, null, "0"));
    }

    ResultActions order(String id) throws Exception {
        return call(get(api("sales-orders/" + id)), seller, tenantA, null).andExpect(status().isOk());
    }

    <T> T read(String orderId, String path) throws Exception {
        return JsonPath.read(order(orderId).andReturn().getResponse().getContentAsString(), path);
    }

    /** Sends the order's current version, plus any more JSON members, each starting with a comma. */
    ResultActions act(String id, String action, String extra) throws Exception {
        Integer version = read(id, "$.version");
        return call(post(api("sales-orders/" + id + "/" + action)), seller, tenantA, "{\"version\":" + version + extra + "}");
    }

    String confirmed(String... lines) throws Exception {
        String id = draft(lines);
        act(id, "confirm", "").andExpect(status().isOk());
        return id;
    }

    ResultActions reserve(String id) throws Exception {
        return call(post(api("sales-orders/" + id + "/reserve")), seller, tenantA, null);
    }

    static String take(String orderLineId, String quantity) {
        return "{\"orderLineId\":\"" + orderLineId + "\",\"quantity\":\"" + quantity + "\"}";
    }

    ResultActions ship(String id, String key, String... lines) throws Exception {
        return call(post(api("sales-orders/" + id + "/shipments")), seller, tenantA,
                "{\"carrier\":\"Own van\",\"idempotencyKey\":\"" + key + "\",\"lines\":[" + String.join(",", lines) + "]}");
    }

    /** Checks the first line of an order. */
    void expectLine(String id, String status, String shipped, String reserved, String backordered) throws Exception {
        order(id).andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.lines[0].shippedQuantity").value(shipped))
                .andExpect(jsonPath("$.lines[0].reservedQuantity").value(reserved))
                .andExpect(jsonPath("$.lines[0].backorderedQuantity").value(backordered));
    }

    void expectStock(String product, String onHand, String reserved, String available) throws Exception {
        call(get(stock(company1, "balances") + "?includeZero=true&warehouseId=" + w1 + "&productId=" + product), admin, tenantA, null)
                .andExpect(jsonPath("$.items[0].onHand").value(onHand))
                .andExpect(jsonPath("$.items[0].reserved").value(reserved))
                .andExpect(jsonPath("$.items[0].available").value(available));
        call(get(stock(company1, "reconciliation")), admin, tenantA, null).andExpect(jsonPath("$.consistent").value(true));
        expectValuesConsistent();
    }
}
