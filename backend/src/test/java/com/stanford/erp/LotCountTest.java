package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** A tracked product is counted batch by batch, or serial number by serial number. */
@AutoConfigureMockMvc
class LotCountTest extends StockCountTestSupport {

    String laptop;

    @BeforeEach
    void setUpLots() throws Exception {
        laptop = createProduct("LAP-1", "Laptop", pcs, "GOODS", "SERIAL");
        receiveLots(tracked, w1, "10", "B1/6/" + day(20), "B2/4/" + day(40));
        receiveLots(laptop, w1, "2", "SN-1", "SN-2");
    }

    private Map<String, Object> lot(String id, String code) throws Exception {
        String body = lines(approver, id, "").andReturn().getResponse().getContentAsString();
        return JsonPath.<List<Map<String, Object>>>read(body, "$.items[?(@.lotCode=='" + code + "')]").getFirst();
    }

    private ResultActions tallyLot(String id, String code, String counted) throws Exception {
        Map<String, Object> line = lot(id, code);
        return record(counter, id, (String) line.get("id"), quantity(counted, (Integer) line.get("version")));
    }

    private void found(String id, String code, String counted) throws Exception {
        tallyLot(id, code, counted).andExpect(status().isOk());
    }

    private ResultActions add(String id, String product, String lot, String expiresOn) throws Exception {
        return call(post(counts("/" + id + "/lines")), counter, tenantA, "{\"productId\":\"" + product + "\",\"lotCode\":"
                + (lot == null ? "null" : "\"" + lot + "\"") + ",\"expiresOn\":" + (expiresOn == null ? "null" : "\"" + expiresOn + "\"") + "}");
    }

    private ResultActions adjustLots(String product, String quantity, String... lots) throws Exception {
        return call(post(stock(company1, "adjustments")), admin, tenantA, withLots(move(product, w1, quantity, "by hand", null), lots));
    }

    @Test
    void everyLotHasItsOwnLine() throws Exception {
        String id = start(w1);
        lines(counter, id, "").andExpect(jsonPath("$.items.length()").value(6));          // flour, widget, 2 batches, 2 serials
        lines(counter, id, "?q=sn-").andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.items[0].tracking").value("SERIAL"));

        // Two of B1 were booked under the wrong number: one batch short, another found, the total unchanged.
        found(id, "B1", "4");
        add(id, tracked, "b3", day(60).toString()).andExpect(status().isCreated()).andExpect(jsonPath("$.lotCode").value("B3"));
        add(id, tracked, "B3", null).andExpect(status().isOk());
        refused(add(id, tracked, "B3", day(61).toString()), 409, "lot_expiry_mismatch");
        refused(add(id, tracked, null, null), 400, "lots_required");
        refused(add(id, widget, "B1", null), 400, "lots_not_allowed");
        found(id, "B3", "2");
        found(id, "B2", "4");
        refused(tallyLot(id, "SN-1", "2"), 400, "invalid_serial_count");
        found(id, "SN-1", "0");
        found(id, "SN-2", "1");
        submitted(id);
        view(approver, id).andExpect(jsonPath("$.different").value(3)).andExpect(jsonPath("$.problems").value(0));
        approve(id).andExpect(status().isOk());
        assertThat(inStock(tracked, w1)).containsExactly("B1/4", "B2/4", "B3/2");
        assertThat(inStock(laptop, w1)).containsExactly("SN-2/1");
        assertThat(onHand(tracked, w1)).isEqualTo("10");
        expectConsistent();
    }

    @Test
    void aSerialNumberInStockElsewhereCannotBeFoundHere() throws Exception {
        String id = start(w2);
        add(id, laptop, "SN-1", null).andExpect(status().isCreated());
        found(id, "SN-1", "1");
        submitted(id);
        assertThat(lot(id, "SN-1").get("problem")).isEqualTo("IN_STOCK");
        refused(approve(id), 409, "serial_in_stock");
        call(post(stock(company1, "issues")), admin, tenantA, withLots(move(laptop, w1, "1", null, null), "SN-1")).andExpect(status().isCreated());
        assertThat(lot(id, "SN-1").get("problem")).isNull();
        approve(id).andExpect(status().isOk());
        assertThat(inStock(laptop, w2)).containsExactly("SN-1/1");
        expectConsistent();
    }

    @Test
    void onlyACorrectionOfTheSameLotMakesACountOutdated() throws Exception {
        String id = start(w1);
        found(id, "B1", "5");
        adjustLots(tracked, "-1", "B2/1").andExpect(status().isCreated());
        submitted(id);
        assertThat(lot(id, "B1").get("problem")).isNull();
        adjustLots(tracked, "-1", "B1/1").andExpect(status().isCreated());
        assertThat(lot(id, "B1").get("problem")).isEqualTo("RECOUNT");
        refused(approve(id), 409, "count_outdated");
        act(approver, id, "send-back", ",\"reason\":\"again\"").andExpect(status().isOk());
        found(id, "B1", "4");
        submitted(id);
        approve(id).andExpect(status().isOk());
        assertThat(inStock(tracked, w1)).containsExactly("B1/4", "B2/3");
        expectConsistent();
    }

    @Test
    void goodsMissingFromOneBatchShowUpBeforePosting() throws Exception {
        String id = start(w1);
        found(id, "B1", "1");
        call(post(stock(company1, "issues")), admin, tenantA, withLots(move(tracked, w1, "3", null, null), "B1/3")).andExpect(status().isCreated());
        submitted(id);
        assertThat(lot(id, "B1").get("problem")).isEqualTo("SHORT");              // 3 left, 5 to take away; B2 does not help
        refused(approve(id), 409, "lot_not_in_stock");
    }
}
