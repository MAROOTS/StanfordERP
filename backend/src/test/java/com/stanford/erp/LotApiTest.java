package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Batches (the TRK-1 fixture) and serial numbers in the stock ledger. */
@AutoConfigureMockMvc
class LotApiTest extends StockTestSupport {

    String laptop;      // tracked by serial number

    @BeforeEach
    void setUpSerials() throws Exception {
        laptop = createProduct("LAP-1", "Laptop", pcs, "GOODS", "SERIAL");
    }

    private ResultActions send(String kind, String json) throws Exception {
        return call(post(stock(company1, kind)), admin, tenantA, json);
    }

    private ResultActions lots(String query) throws Exception {
        return call(get(stock(company1, "lots" + query)), admin, tenantA, null).andExpect(status().isOk());
    }

    private String lotId(String code) throws Exception {
        return JsonPath.read(lots("?q=" + code).andReturn().getResponse().getContentAsString(), "$.items[0].id");
    }

    private void expectConsistent() throws Exception {
        call(get(stock(company1, "reconciliation")), admin, tenantA, null).andExpect(jsonPath("$.consistent").value(true));
        expectValuesConsistent();
    }

    @Test
    void batchesAreReceivedMovedAndTraced() throws Exception {
        send("receipts", withLots(arrive(tracked, w1, "15", null, null), " b1 /10/" + day(30), "B2/5/" + day(10)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lots[0].code").value("B2"))
                .andExpect(jsonPath("$.lots[1].code").value("B1"))
                .andExpect(jsonPath("$.lots[1].quantity").value("10"))
                .andExpect(jsonPath("$.lots[1].expiresOn").value(day(30).toString()));
        send("issues", withLots(move(tracked, w1, "4", null, null), "B2/3", "b1/1")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.quantity").value("-4")).andExpect(jsonPath("$.lots[0].quantity").value("3"));
        send("transfers", withLots(transferJson(tracked, w1, w2, "4", null), "B1/4")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.in.lots[0].code").value("B1"));
        send("adjustments", withLots(move(tracked, w1, "-2", "damaged", null), "B2/2")).andExpect(status().isCreated());
        receiveLots(tracked, w1, "1", "B1/1");                                 // known batch: its expiry need not be given again

        assertThat(inStock(tracked, w1)).containsExactly("B1/6");
        assertThat(inStock(tracked, w2)).containsExactly("B1/4");
        lots("?q=trk").andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.items[0].expired").value(false));
        lots("?expiringWithin=20").andExpect(jsonPath("$.items.length()").value(0));
        lots("?expiringWithin=30&warehouseId=" + w2).andExpect(jsonPath("$.items.length()").value(1));
        call(get(stock(company1, "movements") + "?lotId=" + lotId("B1")), admin, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(5)).andExpect(jsonPath("$.items[0].lots[0].code").value("B1"));
        expectConsistent();
    }

    @Test
    void aSerialNumberIsOneUnitInOnePlace() throws Exception {
        send("receipts", withLots(arrive(laptop, w1, "2", null, null), "sn-1", "SN-2/1")).andExpect(status().isCreated());
        refused(send("receipts", withLots(arrive(laptop, w1, "1", null, null), "SN-1")), 409, "serial_in_stock");
        refused(send("receipts", withLots(arrive(laptop, w2, "1", null, null), "SN-1")), 409, "serial_in_stock");
        refused(send("issues", withLots(move(laptop, w2, "1", null, null), "SN-1")), 409, "insufficient_stock");
        send("transfers", withLots(transferJson(laptop, w1, w2, "1", null), "SN-1")).andExpect(status().isCreated());
        refused(send("issues", withLots(move(laptop, w1, "1", null, null), "SN-1")), 409, "lot_not_in_stock");
        send("issues", withLots(move(laptop, w2, "1", null, null), "SN-1")).andExpect(status().isCreated());
        receiveLots(laptop, w1, "1", "SN-1");                                  // it came back
        assertThat(inStock(laptop, w1)).containsExactly("SN-1/1", "SN-2/1");
        expectConsistent();
    }

    @Test
    void whatMovesMustBeNamedExactly() throws Exception {
        String[][] cases = {
                {arrive(tracked, w1, "5", null, null), "lots_required"},
                {withLots(arrive(tracked, w1, "5", null, null)), "lots_required"},
                {withLots(arrive(widget, w1, "5", null, null), "B1/5"), "lots_not_allowed"},
                {withLots(arrive(tracked, w1, "5", null, null), "B1/4"), "lots_mismatch"},
                {withLots(arrive(tracked, w1, "5", null, null), "B1/3", "b1/2"), "duplicate_lot"},
                {withLots(arrive(tracked, w1, "5", null, null), "B1"), "invalid_lot_quantity"},
                {withLots(arrive(tracked, w1, "5", null, null), "B1/6", "B2/-1"), "invalid_lot_quantity"},
                {withLots(arrive(tracked, w1, "5", null, null), "B1/4.5", "B2/0.5"), "too_many_decimals"},
                {withLots(arrive(tracked, w1, "5", null, null), "B\\u00e9/5"), "invalid_lot_code"},
                {withLots(arrive(laptop, w1, "2", null, null), "SN-1/2"), "invalid_lot_quantity"},
                {withLots(arrive(laptop, w1, "2", null, null), "SN-1"), "lots_mismatch"},
                {withLots(arrive(laptop, w1, "1", null, null), "SN-1/1/2030-01-01"), "expiry_not_allowed"},
        };
        for (String[] c : cases) {
            refused(send("receipts", c[0]), 400, c[1]);
        }
        receiveLots(tracked, w1, "5", "B1/5");
        refused(send("issues", withLots(move(tracked, w1, "1", null, null), "NOPE/1")), 409, "lot_not_in_stock");
        receiveLots(tracked, w1, "5", "B2/5");
        refused(send("issues", withLots(move(tracked, w1, "6", null, null), "B1/6")), 409, "lot_not_in_stock");
        assertThat(inStock(tracked, w1)).containsExactly("B1/5", "B2/5");      // nothing above left a trace
        lots("?q=SN-1").andExpect(jsonPath("$.items.length()").value(0));
        expectConsistent();
    }

    @Test
    void expiredStockIsOnHandButNotAvailable() throws Exception {
        receiveLots(tracked, w1, "3", "OLD/3/" + day(-1));
        receiveLots(tracked, w1, "4", "TODAY/4/" + day(0));                    // the last good day
        call(get(stock(company1, "balances") + "?productId=" + tracked), admin, tenantA, null)
                .andExpect(jsonPath("$.items[0].tracking").value("BATCH"))
                .andExpect(jsonPath("$.items[0].onHand").value("7"))
                .andExpect(jsonPath("$.items[0].expired").value("3"))
                .andExpect(jsonPath("$.items[0].available").value("4"));
        lots("?expiringWithin=-1").andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].expired").value(true));
        refused(send("receipts", withLots(arrive(tracked, w1, "1", null, null), "OLD/1/" + day(9))), 409, "lot_expiry_mismatch");
        send("issues", withLots(move(tracked, w1, "3", "thrown away", null), "OLD/3")).andExpect(status().isCreated());
        expectConsistent();
    }

    @Test
    void anExpiryDateCanBeCorrectedOnRecord() throws Exception {
        receiveLots(tracked, w1, "3", "B1/3/" + day(-1));
        receiveLots(laptop, w1, "1", "SN-1");
        String path = stock(company1, "lots/" + lotId("B1") + "/expiry");
        String json = "{\"expiresOn\":\"" + day(100) + "\",\"reason\":\"Misread label\",\"version\":0}";
        call(put(path), member(tenantA, "inventory.stock.read", "inventory.stock.post"), tenantA, json).andExpect(status().isForbidden());
        call(put(path), admin, tenantA, json).andExpect(status().isNoContent());
        refused(call(put(path), admin, tenantA, json.replace(day(100).toString(), day(5).toString())), 409, "stale_version");
        lots("?q=B1").andExpect(jsonPath("$.items[0].expired").value(false)).andExpect(jsonPath("$.items[0].version").value(1));
        refused(call(put(stock(company1, "lots/" + lotId("SN-1") + "/expiry")), admin, tenantA, json), 400, "expiry_not_allowed");
        call(put(stock(company1, "lots/" + UUID.randomUUID() + "/expiry")), admin, tenantA, json).andExpect(status().isNotFound());
        call(put(stock(companyB, "lots/" + lotId("B1") + "/expiry")), adminB, tenantB, json).andExpect(status().isNotFound());
        assertThat(asContext(admin.userId(), tenantA, () -> jdbc.queryForObject(
                "select count(*) from platform.audit_events where action = 'batch.expiry_changed'", Integer.class))).isEqualTo(1);
    }

    @Test
    void aRetryMustNameTheSameLots() throws Exception {
        String first = withLots(arrive(tracked, w1, "5", null, "k1"), "B1/2", "B2/3");
        send("receipts", first).andExpect(status().isCreated());
        send("receipts", withLots(arrive(tracked, w1, "5", null, "k1"), "b2/3", "B1/2.0")).andExpect(status().isOk())
                .andExpect(jsonPath("$.lots.length()").value(2));
        refused(send("receipts", withLots(arrive(tracked, w1, "5", null, "k1"), "B1/3", "B2/2")), 409, "idempotency_conflict");
        String moved = withLots(transferJson(tracked, w1, w2, "1", "k2"), "B1/1");
        send("transfers", moved).andExpect(status().isCreated());
        send("transfers", moved).andExpect(status().isOk()).andExpect(jsonPath("$.out.lots[0].code").value("B1"));
        refused(send("transfers", moved.replace("B1", "B2")), 409, "idempotency_conflict");
        assertThat(inStock(tracked, w1)).containsExactly("B1/1", "B2/3");
        expectConsistent();
    }
}
