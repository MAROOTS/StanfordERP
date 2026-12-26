package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.ResultActions;

@AutoConfigureMockMvc
class StockCountApiTest extends StockCountTestSupport {

    private static void refused(ResultActions result, int status, String error) throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.error").value(error));
    }

    @Test
    void aCountCorrectsTheStockOnceSomeoneElseApprovesIt() throws Exception {
        String id = start(w1);
        view(counter, id).andExpect(jsonPath("$.number").value(matchesPattern("SC-\\d{4}-00001")))
                .andExpect(jsonPath("$.status").value("COUNTING")).andExpect(jsonPath("$.lines").value(2))
                .andExpect(jsonPath("$.counted").value(0));
        counted(id, widget, "8");
        counted(id, flour, "5.25");
        submitted(id);
        assertThat(onHand(widget, w1)).isEqualTo("10");   // nothing moves before approval
        view(approver, id).andExpect(jsonPath("$.different").value(2)).andExpect(jsonPath("$.problems").value(0))
                .andExpect(jsonPath("$.valueDifference").value("-17.50")).andExpect(jsonPath("$.approvable").value(true));

        approve(id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.selfApproved").value(false)).andExpect(jsonPath("$.valueDifference").value("-17.50"));
        assertThat(onHand(widget, w1)).isEqualTo("8");
        assertThat(onHand(flour, w1)).isEqualTo("5.250");
        expectValue(widget, "8", "10.00", "80.00");
        expectConsistent();
        call(get(stock(company1, "movements") + "?type=ADJUSTMENT&productId=" + widget), admin, tenantA, null)
                .andExpect(jsonPath("$.items[0].quantity").value("-2")).andExpect(jsonPath("$.items[0].sourceType").value("STOCK_COUNT"))
                .andExpect(jsonPath("$.items[0].note").value("Year end"));
        refused(approve(id), 409, "invalid_count_status");
    }

    @Test
    void whoeverCountedOrSubmittedCannotApproveUnlessTheCompanyAllowsIt() throws Exception {
        Actor both = member(tenantA, "inventory.count.read", "inventory.count.record", "inventory.count.approve");
        String id = start(w1);
        tally(both, id, widget, "9").andExpect(status().isOk());
        submitted(id);
        view(both, id).andExpect(jsonPath("$.approvable").value(false));
        refused(act(both, id, "approve", ""), 409, "self_count_approval");
        act(counter, id, "approve", "").andExpect(status().isForbidden());

        String settings = "/api/v1/companies/" + company1 + "/inventory/settings";
        call(put(settings), counter, tenantA, "{\"allowSelfCountApproval\":true,\"version\":0}").andExpect(status().isForbidden());
        call(put(settings), approver, tenantA, "{\"allowSelfCountApproval\":true,\"version\":0}").andExpect(status().isOk());
        refused(call(put(settings), approver, tenantA, "{\"allowSelfCountApproval\":false,\"version\":0}"), 409, "stale_version");
        act(both, id, "approve", "").andExpect(status().isOk()).andExpect(jsonPath("$.selfApproved").value(true));
        assertThat(onHand(widget, w1)).isEqualTo("9");
    }

    @Test
    void stockMayKeepMovingWhilePeopleCount() throws Exception {
        String id = start(w1);
        counted(id, widget, "8");                  // 2 missing out of 10
        receive(widget, w1, "5");
        issue(widget, "3").andExpect(status().isCreated());
        submitted(id);
        approve(id).andExpect(status().isOk());
        assertThat(onHand(widget, w1)).isEqualTo("10");   // 10 + 5 - 3, less the 2 that were missing
        expectConsistent();
    }

    @Test
    void aCorrectionMadeAfterCountingMeansCountingAgain() throws Exception {
        String id = start(w1);
        counted(id, widget, "8");
        adjust(widget, "-2").andExpect(status().isCreated());   // somebody fixes the same loss by hand
        submitted(id);
        assertThat(this.<String>line(id, widget, "problem")).isEqualTo("RECOUNT");
        view(approver, id).andExpect(jsonPath("$.problems").value(1));
        lines(approver, id, "?show=PROBLEM").andExpect(jsonPath("$.items.length()").value(1));
        refused(approve(id), 409, "count_outdated");
        assertThat(onHand(widget, w1)).isEqualTo("8");
        view(approver, id).andExpect(jsonPath("$.status").value("SUBMITTED"));

        act(approver, id, "send-back", ",\"reason\":\"Widgets were adjusted\"").andExpect(status().isOk())
                .andExpect(jsonPath("$.sentBackReason").value("Widgets were adjusted")).andExpect(jsonPath("$.status").value("COUNTING"));
        counted(id, widget, "8");
        submitted(id);
        approve(id).andExpect(status().isOk());
        assertThat(onHand(widget, w1)).isEqualTo("8");
    }

    @Test
    void aCorrectionInAnotherWarehouseDoesNotMatter() throws Exception {
        receive(widget, w2, "10");
        String id = start(w1);
        counted(id, widget, "9");
        call(post(stock(company1, "adjustments")), admin, tenantA, move(widget, w2, "-1", "other store", null)).andExpect(status().isCreated());
        submitted(id);
        approve(id).andExpect(status().isOk());
        assertThat(onHand(widget, w1)).isEqualTo("9");
        assertThat(onHand(widget, w2)).isEqualTo("9");
    }

    @Test
    void uncountedLinesAreLeftAloneAndOnlyOnPurpose() throws Exception {
        String id = start(w1);
        refused(act(counter, id, "submit", ",\"leaveUncounted\":true"), 409, "count_empty");
        counted(id, flour, "0");                   // zero is a count; empty is not
        refused(act(counter, id, "submit", ""), 409, "count_incomplete");
        submitted(id);
        approve(id).andExpect(status().isOk());
        assertThat(onHand(flour, w1)).isEqualTo("0.000");
        assertThat(onHand(widget, w1)).isEqualTo("10");
        expectConsistent();
    }

    @Test
    void theExpectedQuantityIsHiddenUntilALineIsCounted() throws Exception {
        String id = start(w1);
        lines(counter, id, "?q=wid").andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].expected").doesNotExist()).andExpect(jsonPath("$.items[0].onHand").doesNotExist());
        tally(counter, id, widget, "8").andExpect(jsonPath("$.expected").value("10")).andExpect(jsonPath("$.difference").value("-2"))
                .andExpect(jsonPath("$.value").doesNotExist());   // counters do not see costs
        view(counter, id).andExpect(jsonPath("$.valueDifference").doesNotExist());
        assertThat(this.<String>line(id, widget, "value")).isEqualTo("-20.00");
        tally(counter, id, widget, null).andExpect(status().isOk()).andExpect(jsonPath("$.counted").doesNotExist())
                .andExpect(jsonPath("$.expected").doesNotExist()).andExpect(jsonPath("$.countedBy").doesNotExist());
        lines(counter, id, "?show=UNCOUNTED").andExpect(jsonPath("$.items.length()").value(2));
    }

    @Test
    void foundGoodsNeedACostWhenNobodyKnowsIt() throws Exception {
        String gadget = idOf(call(post("/api/v1/companies/" + company1 + "/products"), admin, tenantA,
                "{\"sku\":\"GAD-1\",\"name\":\"Gadget\",\"baseUomId\":\"" + pcs + "\",\"kind\":\"GOODS\",\"tracking\":\"NONE\"}"));
        String id = start(w1);
        String body = "{\"productId\":\"" + gadget + "\"}";
        String lineId = idOf(call(post(counts("/" + id + "/lines")), counter, tenantA, body));
        call(post(counts("/" + id + "/lines")), counter, tenantA, body).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(lineId));
        refused(call(post(counts("/" + id + "/lines")), counter, tenantA, "{\"productId\":\"" + service + "\"}"), 400, "not_stockable");
        refused(call(post(counts("/" + id + "/lines")), counter, tenantA, "{\"productId\":\"" + tracked + "\"}"), 400, "tracking_not_supported");
        counted(id, gadget, "4");
        counted(id, widget, "9");
        submitted(id);
        assertThat(this.<String>line(id, gadget, "problem")).isEqualTo("COST");
        refused(approve(id), 400, "unit_cost_required");
        String cost = "{\"lineId\":\"%s\",\"unitCost\":\"2.50\"}";
        refused(act(approver, id, "approve", ",\"costs\":[" + cost.formatted(line(id, widget, "id").toString()) + "]"), 400, "unit_cost_not_allowed");
        refused(act(approver, id, "approve", ",\"costs\":[" + cost.formatted(UUID.randomUUID()) + "]"), 400, "unknown_count_line");
        act(approver, id, "approve", ",\"costs\":[" + cost.formatted(lineId) + "]").andExpect(status().isOk())
                .andExpect(jsonPath("$.valueDifference").value("0.00"));   // 10.00 found, 10.00 lost
        expectValue(gadget, "4", "2.50", "10.00");
        assertThat(onHand(gadget, w1)).isEqualTo("4");
    }

    @Test
    void lossesThatNoLongerFitAreRefusedAsAWhole() throws Exception {
        String id = start(w1);
        counted(id, widget, "6");
        counted(id, flour, "4");
        issue(widget, "8").andExpect(status().isCreated());   // 2 left, and the count says 4 are missing
        submitted(id);
        assertThat(this.<String>line(id, widget, "problem")).isEqualTo("SHORT");
        refused(approve(id), 409, "insufficient_stock");
        assertThat(onHand(flour, w1)).isEqualTo("5.000");
        assertThat(onHand(widget, w1)).isEqualTo("2");
        expectConsistent();
    }

    @Test
    void aWarehouseHasOneOpenCountAtATime() throws Exception {
        String json = startJson(w1, "k1");
        String id = idOf(call(post(counts("")), counter, tenantA, json));
        call(post(counts("")), counter, tenantA, json).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        refused(call(post(counts("")), counter, tenantA, startJson(w2, "k1")), 409, "idempotency_conflict");
        refused(call(post(counts("")), counter, tenantA, startJson(w1, "k2")), 409, "count_in_progress");
        start(w2);
        act(counter, id, "cancel", ",\"reason\":\"Wrong store\"").andExpect(status().isOk()).andExpect(jsonPath("$.endReason").value("Wrong store"));
        refused(tally(counter, id, widget, "1"), 409, "invalid_count_status");
        start(w1);
        call(get(counts("?status=CANCELLED")), counter, tenantA, null).andExpect(jsonPath("$.items.length()").value(1));
        call(get(counts("?warehouseId=" + w1)), counter, tenantA, null).andExpect(jsonPath("$.items.length()").value(2));
    }

    @Test
    void aSheetCanCoverOneCategory() throws Exception {
        String category = idOf(call(post("/api/v1/companies/" + company1 + "/product-categories"), admin, tenantA, "{\"name\":\"Tools\"}"));
        String saw = idOf(call(post("/api/v1/companies/" + company1 + "/products"), admin, tenantA, "{\"sku\":\"SAW-1\",\"name\":\"Saw\","
                + "\"categoryId\":\"" + category + "\",\"baseUomId\":\"" + pcs + "\",\"kind\":\"GOODS\",\"tracking\":\"NONE\"}"));
        receive(saw, w1, "3");
        String json = startJson(w1, "cat").replace("\"reason\"", "\"categoryId\":\"%s\",\"reason\"");
        refused(call(post(counts("")), counter, tenantA, json.formatted(UUID.randomUUID())), 400, "unknown_category");
        call(post(counts("")), counter, tenantA, json.formatted(category)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines").value(1)).andExpect(jsonPath("$.categoryName").value("Tools"));
    }

    @Test
    void recordingIsRetrySafeAndNeverSilentlyOverwrites() throws Exception {
        Actor second = member(tenantA, "inventory.count.read", "inventory.count.record");
        String id = start(w1);
        String lineId = line(id, widget, "id");
        record(counter, id, lineId, quantity("8", 0)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        record(counter, id, lineId, quantity("8.0", 0)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));   // a retry
        refused(record(counter, id, lineId, quantity("7", 0)), 409, "stale_version");
        refused(record(second, id, lineId, quantity("8", 0)), 409, "stale_version");
        record(second, id, lineId, quantity("9", 1)).andExpect(status().isOk());
        Integer audited = asContext(admin.userId(), tenantA, () -> jdbc.queryForObject(
                "select count(*) from platform.audit_events where action = 'stock_count.recounted' and summary::text like '%\"8\"%'", Integer.class));
        assertThat(audited).isEqualTo(1);
    }

    @Test
    void aRemarkAddedLaterDoesNotChangeWhatWasFound() throws Exception {
        String id = start(w1);
        String lineId = line(id, widget, "id");
        counted(id, widget, "8");
        issue(widget, "3").andExpect(status().isCreated());
        record(counter, id, lineId, "{\"counted\":\"8\",\"note\":\"Two broken\",\"version\":1}").andExpect(status().isOk())
                .andExpect(jsonPath("$.expected").value("10")).andExpect(jsonPath("$.difference").value("-2"));
        record(counter, id, lineId, "{\"counted\":\"7\",\"note\":\"Two broken\",\"version\":2}").andExpect(status().isOk())
                .andExpect(jsonPath("$.expected").value("7")).andExpect(jsonPath("$.difference").value("0"));   // really counted again
    }

    @Test
    void badQuantitiesAreRefused() throws Exception {
        String id = start(w1);
        refused(tally(counter, id, widget, "-1"), 400, "invalid_count");
        refused(tally(counter, id, widget, "1.5"), 400, "too_many_decimals");
        refused(tally(counter, id, widget, "1000000000"), 400, "invalid_count");
        record(counter, id, UUID.randomUUID().toString(), quantity("1", 0)).andExpect(status().isNotFound());
        refused(lines(counter, id, "?show=NONSENSE"), 400, "invalid_filter");
    }

    @Test
    void onlyTheRightPeopleOfTheRightTenantGetIn() throws Exception {
        String id = start(w1);
        counted(id, widget, "9");
        Actor reader = member(tenantA, "inventory.count.read");
        Actor nobody = member(tenantA, "inventory.stock.read");
        Actor foreign = member(tenantB, "inventory.count.read", "inventory.count.record", "inventory.count.approve");
        call(get(counts("/" + id)), nobody, tenantA, null).andExpect(status().isForbidden());
        call(post(counts("")), reader, tenantA, startJson(w2, "r")).andExpect(status().isForbidden());
        tally(reader, id, widget, "1").andExpect(status().isForbidden());
        act(reader, id, "submit", "").andExpect(status().isForbidden());
        call(get(counts("/" + id)), foreign, tenantB, null).andExpect(status().isNotFound());
        call(get("/api/v1/companies/" + company2 + "/stock-counts/" + id), counter, tenantA, null).andExpect(status().isNotFound());
        refused(call(post(counts("")), counter, tenantA, startJson(wOther, "x")), 400, "unknown_warehouse");

        submitted(id);
        act(reader, id, "send-back", ",\"reason\":\"x\"").andExpect(status().isForbidden());
        Actor other = member(tenantA, "inventory.count.read", "inventory.count.record");
        act(other, id, "send-back", ",\"reason\":\"x\"").andExpect(status().isForbidden());   // not theirs to take back
        act(counter, id, "send-back", ",\"reason\":\"Too soon\"").andExpect(status().isOk());
    }
}
