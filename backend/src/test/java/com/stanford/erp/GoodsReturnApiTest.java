package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

@AutoConfigureMockMvc
class GoodsReturnApiTest extends PurchasingTestSupport {

    private static final String REPLACE = ",\"replacementExpected\":true";

    /** An approved order for 10 widgets at 5.00, with this many received into W1. */
    private String received(String quantity) throws Exception {
        String id = approved(line(widget, "10", "5", "16"));
        receiveOrder(id, "in-" + id, take(lineId(id, 0), quantity)).andExpect(status().isCreated());
        return id;
    }

    private void expect(String id, String orderStatus, String received, String onHand) throws Exception {
        order(id).andExpect(jsonPath("$.status").value(orderStatus))
                .andExpect(jsonPath("$.lines[0].receivedQuantity").value(received));
        assertThat(onHand(widget, w1)).isEqualTo(onHand);
        call(get(stock(company1, "reconciliation")), admin, tenantA, null).andExpect(jsonPath("$.consistent").value(true));
    }

    @Test
    void aCorrectionUndoesAReceiptAndTheOrderWaitsAgain() throws Exception {
        String id = received("10");
        expect(id, "RECEIVED", "10", "10");
        takeBack(id, 0, "CORRECTION", "c1", "3", "").andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value(org.hamcrest.Matchers.startsWith("GRC-")))
                .andExpect(jsonPath("$.reopensOrder").value(true));
        expect(id, "PARTIALLY_RECEIVED", "7", "7");
        order(id).andExpect(jsonPath("$.receipts[0].lines[0].quantity").value("10"))      // the receipt is untouched
                .andExpect(jsonPath("$.receipts[0].lines[0].returnableQuantity").value("7"))
                .andExpect(jsonPath("$.returns[0].reason").value("Test reason"));
        call(get(stock(company1, "movements")), admin, tenantA, null)
                .andExpect(jsonPath("$.items[0].type").value("ADJUSTMENT")).andExpect(jsonPath("$.items[0].quantity").value("-3"))
                .andExpect(jsonPath("$.items[0].sourceType").value("RECEIPT_CORRECTION"));

        receiveOrder(id, "again", take(lineId(id, 0), "3")).andExpect(status().isCreated());
        expect(id, "RECEIVED", "10", "10");
    }

    @Test
    void anOrderWithEverythingCorrectedCanBeCancelled() throws Exception {
        String id = received("4");
        end("cancel", id).andExpect(status().isConflict());
        takeBack(id, 0, "CORRECTION", "c1", "4", "").andExpect(status().isCreated());
        expect(id, "APPROVED", "0", "0");
        end("cancel", id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void aReturnReopensTheOrderOnlyWhenAReplacementIsExpected() throws Exception {
        String id = received("10");
        takeBack(id, 0, "RETURN", "r1", "2", "").andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value(org.hamcrest.Matchers.startsWith("RTS-")));
        expect(id, "RECEIVED", "10", "8");
        takeBack(id, 0, "RETURN", "r2", "1", REPLACE).andExpect(status().isCreated());
        expect(id, "PARTIALLY_RECEIVED", "9", "7");
        call(get(stock(company1, "movements")), admin, tenantA, null)
                .andExpect(jsonPath("$.items[0].type").value("ISSUE"))
                .andExpect(jsonPath("$.items[0].sourceType").value("SUPPLIER_RETURN"));
        // Everything leaves at the cost it arrived with.
        Integer wrongCost = asContext(buyer.userId(), tenantA, () -> jdbc.queryForObject(
                "select count(*) from inventory.stock_movements where source_type <> 'GOODS_RECEIPT' and unit_cost is distinct from 5",
                Integer.class));
        assertThat(wrongCost).isZero();
    }

    @Test
    void moreThanArrivedOrMoreThanIsInStockIsRefused() throws Exception {
        String id = received("10");
        takeBack(id, 0, "RETURN", "a", "11", "").andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("over_return"));
        takeBack(id, 0, "RETURN", "b", "6", "").andExpect(status().isCreated());
        takeBack(id, 0, "CORRECTION", "c", "5", "").andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("over_return"));

        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w1, "3", null, null)).andExpect(status().isCreated());
        takeBack(id, 0, "CORRECTION", "d", "4", "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("insufficient_stock"));
        expect(id, "RECEIVED", "10", "1");   // a refusal leaves nothing behind
        order(id).andExpect(jsonPath("$.returns.length()").value(1));
    }

    @Test
    void goodsMovedElsewhereAreReturnedFromWhereTheyAre() throws Exception {
        String id = received("10");
        call(post(stock(company1, "transfers")), admin, tenantA, transferJson(widget, w1, w2, "10", null)).andExpect(status().isCreated());
        String fromW2 = ",\"warehouseId\":\"" + w2 + "\"";
        takeBack(id, 0, "RETURN", "a", "1", "").andExpect(status().isConflict());
        takeBack(id, 0, "CORRECTION", "b", "1", fromW2).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("wrong_warehouse"));
        takeBack(id, 0, "RETURN", "c", "1", ",\"warehouseId\":\"" + wOther + "\"").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unknown_warehouse"));
        takeBack(id, 0, "RETURN", "d", "1", fromW2).andExpect(status().isCreated()).andExpect(jsonPath("$.warehouseCode").value("W2"));
        assertThat(onHand(widget, w2)).isEqualTo("9");
    }

    @Test
    void aClosedOrderCanStillBeCorrectedButStaysClosed() throws Exception {
        String id = received("6");
        end("close", id).andExpect(status().isOk());
        takeBack(id, 0, "RETURN", "a", "1", REPLACE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("invalid_order_status"));
        takeBack(id, 0, "RETURN", "b", "1", "").andExpect(status().isCreated());
        takeBack(id, 0, "CORRECTION", "c", "2", "").andExpect(status().isCreated());
        expect(id, "CLOSED", "4", "3");
    }

    @Test
    void anArchivedProductCanStillGoBack() throws Exception {
        String id = received("5");
        call(put("/api/v1/companies/" + company1 + "/products/" + widget), admin, tenantA,
                "{\"name\":\"Widget\",\"status\":\"ARCHIVED\",\"version\":0}").andExpect(status().isOk());
        takeBack(id, 0, "RETURN", "a", "5", "").andExpect(status().isCreated());
    }

    @Test
    void requestsAreValidatedAndRetriesPostOnce() throws Exception {
        String id = received("10");
        takeBack(id, 0, "OTHER", "a", "1", "").andExpect(status().isBadRequest());
        takeBack(id, 0, "RETURN", "a", "0", "").andExpect(status().isBadRequest());
        takeBack(id, 0, "RETURN", "a", "1.5", "").andExpect(jsonPath("$.error").value("too_many_decimals"));
        takeBack(id, 0, "RETURN", "a", "1", ",\"returnedAt\":\"2020-01-01T00:00:00Z\"").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("return_before_receipt"));
        takeBack(id, 0, "RETURN", "a", "2", "").andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value(org.hamcrest.Matchers.endsWith("-00001")));   // refusals left no gap
        takeBack(id, 0, "RETURN", "a", "2", "").andExpect(status().isOk());
        takeBack(id, 0, "RETURN", "a", "3", "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("idempotency_conflict"));
        assertThat(onHand(widget, w1)).isEqualTo("8");
    }

    @Test
    void permissionTenantAndReceiptAreAllChecked() throws Exception {
        String id = received("5");
        String other = received("5");
        String receipt = read(id, "$.receipts[0].id");
        String line = read(id, "$.receipts[0].lines[0].id");
        String otherLine = read(other, "$.receipts[0].lines[0].id");
        String path = orders(company1) + "/" + id + "/receipts/" + receipt + "/returns";
        String body = returnJson("RETURN", "x", line, "1", "");
        call(post(path), manager, tenantA, body).andExpect(status().isForbidden());
        Actor intruder = member(tenantB, "procurement.order.read", "procurement.return.post");
        call(post(path), intruder, tenantB, body).andExpect(status().isNotFound());
        call(post(path.replace(id, other)), buyer, tenantA, body).andExpect(status().isNotFound());   // not that order's receipt
        call(post(path), buyer, tenantA, returnJson("RETURN", "y", otherLine, "1", "")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unknown_receipt_line"));
        takeBack(id, 0, "CORRECTION", "z", "1", "").andExpect(status().isCreated());
        call(get("/api/v1/audit-events?size=100"), admin, tenantA, null)
                .andExpect(jsonPath("$.items[?(@.action=='goods_receipt.corrected')].summary.after.reason").value("Test reason"));
    }
}
