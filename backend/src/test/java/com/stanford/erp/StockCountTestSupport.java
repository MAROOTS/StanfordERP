package com.stanford.erp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.web.servlet.ResultActions;

/** The stock fixtures, 10 widgets and 5.000 kg of flour in W1, someone who counts and someone who approves. */
abstract class StockCountTestSupport extends StockTestSupport {

    Actor counter;
    Actor approver;

    @BeforeEach
    void setUpCounting() throws Exception {
        counter = member(tenantA, "inventory.count.read", "inventory.count.record");
        approver = member(tenantA, "inventory.count.read", "inventory.count.approve", "inventory.cost.read", "inventory.settings.manage");
        receive(widget, w1, "10");
        receive(flour, w1, "5");
    }

    String counts(String path) {
        return "/api/v1/companies/" + company1 + "/stock-counts" + path;
    }

    static String startJson(String warehouse, String key) {
        return "{\"warehouseId\":\"" + warehouse + "\",\"reason\":\"Year end\",\"idempotencyKey\":\"" + key + "\"}";
    }

    String start(String warehouse) throws Exception {
        return idOf(call(post(counts("")), counter, tenantA, startJson(warehouse, UUID.randomUUID().toString())));
    }

    ResultActions view(Actor actor, String id) throws Exception {
        return call(get(counts("/" + id)), actor, tenantA, null).andExpect(status().isOk());
    }

    <T> T read(String id, String path) throws Exception {
        return JsonPath.read(view(approver, id).andReturn().getResponse().getContentAsString(), path);
    }

    ResultActions lines(Actor actor, String id, String query) throws Exception {
        return call(get(counts("/" + id + "/lines" + query)), actor, tenantA, null);
    }

    <T> T line(String id, String product, String field) throws Exception {
        String body = lines(approver, id, "").andReturn().getResponse().getContentAsString();
        return JsonPath.<List<T>>read(body, "$.items[?(@.productId=='" + product + "')]." + field).get(0);
    }

    static String quantity(String counted, int version) {
        return "{\"counted\":" + (counted == null ? "null" : "\"" + counted + "\"") + ",\"version\":" + version + "}";
    }

    ResultActions record(Actor actor, String id, String lineId, String json) throws Exception {
        return call(put(counts("/" + id + "/lines/" + lineId)), actor, tenantA, json);
    }

    ResultActions tally(Actor actor, String id, String product, String counted) throws Exception {
        Integer version = line(id, product, "version");
        return record(actor, id, line(id, product, "id"), quantity(counted, version));
    }

    void counted(String id, String product, String counted) throws Exception {
        tally(counter, id, product, counted).andExpect(status().isOk());
    }

    ResultActions act(Actor actor, String id, String action, String extra) throws Exception {
        Integer version = read(id, "$.version");
        return call(post(counts("/" + id + "/" + action)), actor, tenantA, "{\"version\":" + version + extra + "}");
    }

    void submitted(String id) throws Exception {
        act(counter, id, "submit", ",\"leaveUncounted\":true").andExpect(status().isOk());
    }

    ResultActions approve(String id) throws Exception {
        return act(approver, id, "approve", "");
    }

    ResultActions adjust(String product, String quantity) throws Exception {
        return call(post(stock(company1, "adjustments")), admin, tenantA, move(product, w1, quantity, "by hand", null));
    }

    ResultActions issue(String product, String quantity) throws Exception {
        return call(post(stock(company1, "issues")), admin, tenantA, move(product, w1, quantity, null, null));
    }

    void expectConsistent() throws Exception {
        call(get(stock(company1, "reconciliation")), admin, tenantA, null).andExpect(jsonPath("$.consistent").value(true));
        expectValuesConsistent();
    }
}
