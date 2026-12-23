package com.stanford.erp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.web.servlet.ResultActions;

/** The stock fixtures plus a supplier, a buyer who prepares orders and a manager who approves them. */
abstract class PurchasingTestSupport extends StockTestSupport {

    static final String[] BUYER = {"organization.company.read", "procurement.supplier.read", "procurement.supplier.manage",
            "procurement.order.read", "procurement.order.manage", "procurement.receipt.post",
            "procurement.return.post"};
    static final String[] MANAGER = {"organization.company.read", "procurement.order.read", "procurement.order.manage",
            "procurement.order.approve", "procurement.settings.manage"};

    Actor buyer;
    Actor manager;
    String supplier;

    @BeforeEach
    void setUpPurchasing() throws Exception {
        buyer = member(tenantA, BUYER);
        manager = member(tenantA, MANAGER);
        supplier = createSupplier("ACME", null);
    }

    String createSupplier(String code, String currency) throws Exception {
        return idOf(call(post("/api/v1/companies/" + company1 + "/suppliers"), buyer, tenantA, "{\"code\":\"" + code
                + "\",\"name\":\"" + code + " Supplies\",\"paymentTermsDays\":30,\"currency\":" + quoted(currency) + "}"));
    }

    static String orders(String companyId) {
        return "/api/v1/companies/" + companyId + "/purchase-orders";
    }

    static String quoted(String s) {
        return s == null ? "null" : "\"" + s + "\"";
    }

    static String line(String productId, String quantity, String price, String tax) {
        return "{\"productId\":\"" + productId + "\",\"quantity\":\"" + quantity + "\",\"unitPrice\":\"" + price
                + "\",\"taxPercent\":\"" + tax + "\"}";
    }

    /** extra: either an idempotencyKey or a version, plus any optional fields, as raw JSON members. */
    String orderJson(String extra, String... lines) {
        return "{\"supplierId\":\"" + supplier + "\",\"warehouseId\":\"" + w1 + "\"," + extra + ",\"lines\":["
                + String.join(",", lines) + "]}";
    }

    static String key() {
        return "\"idempotencyKey\":\"" + UUID.randomUUID() + "\"";
    }

    String draft(String... lines) throws Exception {
        return idOf(call(post(orders(company1)), buyer, tenantA, orderJson(key(), lines)));
    }

    ResultActions order(String id) throws Exception {
        return call(get(orders(company1) + "/" + id), buyer, tenantA, null).andExpect(status().isOk());
    }

    <T> T read(String orderId, String path) throws Exception {
        return JsonPath.read(order(orderId).andReturn().getResponse().getContentAsString(), path);
    }

    ResultActions approve(Actor actor, String id) throws Exception {
        Integer version = read(id, "$.version");
        return call(post(orders(company1) + "/" + id + "/approve"), actor, tenantA, "{\"version\":" + version + "}");
    }

    String approved(String... lines) throws Exception {
        String id = draft(lines);
        approve(manager, id).andExpect(status().isOk());
        return id;
    }

    ResultActions end(String action, String id) throws Exception {
        Integer version = read(id, "$.version");
        return call(post(orders(company1) + "/" + id + "/" + action), buyer, tenantA,
                "{\"version\":" + version + ",\"reason\":\"No longer needed\"}");
    }

    String lineId(String orderId, int index) throws Exception {
        return read(orderId, "$.lines[" + index + "].id");
    }

    static String take(String orderLineId, String quantity) {
        return "{\"orderLineId\":\"" + orderLineId + "\",\"quantity\":\"" + quantity + "\"}";
    }

    String receiptJson(String key, String... lines) {
        return "{\"warehouseId\":\"" + w1 + "\",\"deliveryNote\":\"DN-1\",\"idempotencyKey\":\"" + key + "\",\"lines\":["
                + String.join(",", lines) + "]}";
    }

    ResultActions receiveOrder(String orderId, String key, String... lines) throws Exception {
        return call(post(orders(company1) + "/" + orderId + "/receipts"), buyer, tenantA, receiptJson(key, lines));
    }

    /** kind: CORRECTION or RETURN. extra: more JSON members, each starting with a comma. */
    ResultActions takeBack(String orderId, int receipt, String kind, String key, String quantity, String extra) throws Exception {
        String receiptId = read(orderId, "$.receipts[" + receipt + "].id");
        String lineId = read(orderId, "$.receipts[" + receipt + "].lines[0].id");
        return call(post(orders(company1) + "/" + orderId + "/receipts/" + receiptId + "/returns"), buyer, tenantA,
                returnJson(kind, key, lineId, quantity, extra));
    }

    static String returnJson(String kind, String key, String receiptLineId, String quantity, String extra) {
        return "{\"kind\":\"" + kind + "\",\"reason\":\"Test reason\",\"idempotencyKey\":\"" + key + "\"" + extra
                + ",\"lines\":[{\"receiptLineId\":\"" + receiptLineId + "\",\"quantity\":\"" + quantity + "\"}]}";
    }

    void settings(boolean selfApproval, String overReceipt, int version) throws Exception {
        call(put("/api/v1/companies/" + company1 + "/purchasing/settings"), manager, tenantA,
                "{\"allowSelfApproval\":" + selfApproval + ",\"overReceiptPercent\":\"" + overReceipt + "\",\"version\":"
                        + version + "}").andExpect(status().isOk());
    }
}
