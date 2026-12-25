package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

@AutoConfigureMockMvc
class StockLedgerApiTest extends StockTestSupport {

    @Test
    void receiptsAndIssuesMoveTheBalance() throws Exception {
        call(post(stock(company1, "receipts")), admin, tenantA, arrive(widget, w1, "100", null, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("RECEIPT"))
                .andExpect(jsonPath("$.quantity").value("100"))
                .andExpect(jsonPath("$.sku").value("WID-1"));
        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w1, "30", null, null))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.quantity").value("-30"));

        call(get(stock(company1, "balances")), admin, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].onHand").value("70"))
                .andExpect(jsonPath("$.items[0].warehouseCode").value("W1"));
        call(get(stock(company1, "movements")), admin, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].type").value("ISSUE"));      // newest first

        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w1, "70", null, null)).andExpect(status().isCreated());
        call(get(stock(company1, "balances")), admin, tenantA, null).andExpect(jsonPath("$.items.length()").value(0));
        call(get(stock(company1, "balances") + "?includeZero=true"), admin, tenantA, null)
                .andExpect(jsonPath("$.items[0].onHand").value("0"));
    }

    @Test
    void stockCanNeverGoNegativeAndAFailedIssueChangesNothing() throws Exception {
        receive(widget, w1, "10");

        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w1, "11", null, null))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("insufficient_stock"));
        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w2, "1", null, null))   // never held stock there
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("insufficient_stock"));

        assertThat(onHand(widget, w1)).isEqualTo("10");
        call(get(stock(company1, "movements")), admin, tenantA, null).andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void quantitiesMustFitTheUnitsPrecision() throws Exception {
        call(post(stock(company1, "receipts")), admin, tenantA, arrive(flour, w1, "2.5", null, null))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.quantity").value("2.500"));
        call(post(stock(company1, "receipts")), admin, tenantA, arrive(flour, w1, "2.5555", null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("too_many_decimals"));
        call(post(stock(company1, "receipts")), admin, tenantA, arrive(widget, w1, "1.5", null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("too_many_decimals"));
        for (String bad : new String[] {"0", "-1", "1000000000"}) {
            call(post(stock(company1, "receipts")), admin, tenantA, arrive(widget, w1, bad, null, null))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_quantity"));
        }
        assertThat(onHand(flour, w1)).isEqualTo("2.500");
    }

    @Test
    void adjustmentsNeedAReasonCanBeNegativeAndAreAudited() throws Exception {
        receive(widget, w1, "10");

        call(post(stock(company1, "adjustments")), admin, tenantA, move(widget, w1, "-3", "Stocktake: 3 damaged", null))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.quantity").value("-3"));
        call(post(stock(company1, "adjustments")), admin, tenantA, move(widget, w1, "5", "Found in the back room", null))
                .andExpect(status().isCreated());
        assertThat(onHand(widget, w1)).isEqualTo("12");

        call(post(stock(company1, "adjustments")), admin, tenantA, move(widget, w1, "5", null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("note_required"));
        call(post(stock(company1, "adjustments")), admin, tenantA, move(widget, w1, "0", "nothing", null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_quantity"));
        call(post(stock(company1, "adjustments")), admin, tenantA, move(widget, w1, "-100", "too much", null))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("insufficient_stock"));

        call(get("/api/v1/audit-events?entityType=stock"), admin, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(2))               // failed attempts left no trace
                .andExpect(jsonPath("$.items[0].action").value("stock.adjusted"));
    }

    @Test
    void transfersMoveStockBetweenWarehousesAtomically() throws Exception {
        receive(widget, w1, "50");

        String body = call(post(stock(company1, "transfers")), admin, tenantA, transferJson(widget, w1, w2, "20", null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.out.quantity").value("-20"))
                .andExpect(jsonPath("$.in.quantity").value("20"))
                .andReturn().getResponse().getContentAsString();
        String transferId = JsonPath.read(body, "$.transferId");
        assertThat((String) JsonPath.read(body, "$.out.transferId")).isEqualTo(transferId);
        assertThat((String) JsonPath.read(body, "$.in.transferId")).isEqualTo(transferId);
        assertThat(onHand(widget, w1)).isEqualTo("30");
        assertThat(onHand(widget, w2)).isEqualTo("20");

        call(post(stock(company1, "transfers")), admin, tenantA, transferJson(widget, w1, w1, "1", null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("same_warehouse"));
        call(post(stock(company1, "transfers")), admin, tenantA, transferJson(widget, w1, w2, "100", null))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("insufficient_stock"));
        assertThat(onHand(widget, w1)).isEqualTo("30");                  // the failed transfer changed neither side
        assertThat(onHand(widget, w2)).isEqualTo("20");

        call(get(stock(company1, "movements") + "?type=TRANSFER_OUT"), admin, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void onlyStockableActiveGoodsInTheRightCompanyCanMove() throws Exception {
        call(post(stock(company1, "receipts")), admin, tenantA, arrive(service, w1, "1", null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("not_stockable"));
        call(post(stock(company1, "receipts")), admin, tenantA, arrive(tracked, w1, "1", null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("tracking_not_supported"));
        call(post(stock(company1, "receipts")), admin, tenantA, arrive(UUID.randomUUID().toString(), w1, "1", null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unknown_product"));
        call(post(stock(company1, "receipts")), admin, tenantA, arrive(widget, wOther, "1", null, null))   // company 2's warehouse
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unknown_warehouse"));

        // an archived product can still send its remaining stock out, but cannot take more in
        receive(widget, w1, "10");
        call(put("/api/v1/companies/" + company1 + "/products/" + widget), admin, tenantA,
                "{\"name\":\"Widget\",\"description\":null,\"categoryId\":null,\"status\":\"ARCHIVED\",\"version\":0}")
                .andExpect(status().isOk());
        call(post(stock(company1, "receipts")), admin, tenantA, arrive(widget, w1, "1", null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("product_archived"));
        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w1, "4", null, null)).andExpect(status().isCreated());
    }

    @Test
    void readingPostingAndAdjustingArePermissionsOfTheirOwn() throws Exception {
        Actor reader = member(tenantA, "inventory.stock.read");
        Actor poster = member(tenantA, "inventory.stock.read", "inventory.stock.post");

        call(get(stock(company1, "balances")), reader, tenantA, null).andExpect(status().isOk());
        call(get(stock(company1, "reconciliation")), reader, tenantA, null).andExpect(status().isOk());
        call(post(stock(company1, "receipts")), reader, tenantA, arrive(widget, w1, "1", null, null))
                .andExpect(status().isForbidden());

        call(post(stock(company1, "receipts")), poster, tenantA, arrive(widget, w1, "5", null, null)).andExpect(status().isCreated());
        call(post(stock(company1, "adjustments")), poster, tenantA, move(widget, w1, "1", "fix", null))
                .andExpect(status().isForbidden());
    }

    @Test
    void retriesWithTheSameKeyPostOnceAndADifferentRequestIsRefused() throws Exception {
        String first = call(post(stock(company1, "receipts")), admin, tenantA, arrive(widget, w1, "5", null, "retry-1"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String second = call(post(stock(company1, "receipts")), admin, tenantA, arrive(widget, w1, "5", null, "retry-1"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();   // 200: the original, not a new posting

        assertThat((String) JsonPath.read(second, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat(onHand(widget, w1)).isEqualTo("5");

        call(post(stock(company1, "receipts")), admin, tenantA, arrive(widget, w1, "9", null, "retry-1"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("idempotency_conflict"));
        assertThat(onHand(widget, w1)).isEqualTo("5");

        receive(widget, w1, "20");
        call(post(stock(company1, "transfers")), admin, tenantA, transferJson(widget, w1, w2, "10", "xfer-1")).andExpect(status().isCreated());
        call(post(stock(company1, "transfers")), admin, tenantA, transferJson(widget, w1, w2, "10", "xfer-1")).andExpect(status().isOk());
        assertThat(onHand(widget, w2)).isEqualTo("10");
    }

    @Test
    void reconciliationProvesTheSnapshotMatchesTheLedgerAndCatchesTampering() throws Exception {
        receive(widget, w1, "40");
        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w1, "15", null, null)).andExpect(status().isCreated());
        call(post(stock(company1, "transfers")), admin, tenantA, transferJson(widget, w1, w2, "5", null)).andExpect(status().isCreated());
        call(get(stock(company1, "reconciliation")), admin, tenantA, null)
                .andExpect(jsonPath("$.consistent").value(true)).andExpect(jsonPath("$.discrepancies.length()").value(0));

        adminJdbc().update("update inventory.stock_balances set on_hand = on_hand + 5 where warehouse_id = ?", UUID.fromString(w1));
        call(get(stock(company1, "reconciliation")), admin, tenantA, null)
                .andExpect(jsonPath("$.consistent").value(false))
                .andExpect(jsonPath("$.discrepancies[0].sku").value("WID-1"))
                .andExpect(jsonPath("$.discrepancies[0].warehouseCode").value("W1"))
                .andExpect(jsonPath("$.discrepancies[0].balance").value("25"))
                .andExpect(jsonPath("$.discrepancies[0].ledger").value("20"));

        adminJdbc().update("update inventory.stock_balances set on_hand = on_hand - 5 where warehouse_id = ?", UUID.fromString(w1));
        call(get(stock(company1, "reconciliation")), admin, tenantA, null).andExpect(jsonPath("$.consistent").value(true));
    }

    @Test
    void movementsCanBeFilteredAndPaged() throws Exception {
        receive(widget, w1, "10");
        receive(flour, w1, "4");
        receive(widget, w2, "3");

        call(get(stock(company1, "movements") + "?size=2&page=0"), admin, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.hasMore").value(true));
        call(get(stock(company1, "movements") + "?size=2&page=1"), admin, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.hasMore").value(false));
        call(get(stock(company1, "movements") + "?productId=" + widget), admin, tenantA, null).andExpect(jsonPath("$.items.length()").value(2));
        call(get(stock(company1, "movements") + "?warehouseId=" + w2), admin, tenantA, null).andExpect(jsonPath("$.items.length()").value(1));
        call(get(stock(company1, "movements") + "?type=BOGUS"), admin, tenantA, null).andExpect(status().isBadRequest());
    }

    @Test
    void stockIsTenantIsolated() throws Exception {
        receive(widget, w1, "10");

        call(get(stock(company1, "balances")), adminB, tenantB, null).andExpect(status().isNotFound());
        call(get(stock(company1, "movements")), adminB, tenantB, null).andExpect(status().isNotFound());
        call(post(stock(companyB, "receipts")), adminB, tenantB, arrive(widget, w1, "5", null, null))   // another tenant's ids
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unknown_product"));
        assertThat(onHand(widget, w1)).isEqualTo("10");
    }
}