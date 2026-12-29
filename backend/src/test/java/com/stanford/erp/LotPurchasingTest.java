package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Batches and serial numbers on goods receipts, corrections and supplier returns. */
@AutoConfigureMockMvc
class LotPurchasingTest extends PurchasingTestSupport {

    private ResultActions back(String orderId, int receipt, String kind, String quantity, String... lots) throws Exception {
        String lineId = read(orderId, "$.receipts[" + receipt + "].lines[0].id");
        String receiptId = read(orderId, "$.receipts[" + receipt + "].id");
        String json = returnJson(kind, UUID.randomUUID().toString(), lineId, quantity, "");
        String line = json.substring(json.indexOf("[") + 1, json.lastIndexOf("]"));
        return call(post(
                orders(company1) + "/" + orderId + "/receipts/" + receiptId + "/returns"), buyer, tenantA, json.replace(line, withLots(line, lots)));
    }

    @Test
    void aReceiptRecordsWhatArrivedAndOnlyThatCanGoBack() throws Exception {
        String id = approved(line(tracked, "20", "7", "0"));
        String line = lineId(id, 0);
        refused(receiveOrder(id, "g0", take(line, "10")), 400, "lots_required");
        order(id).andExpect(jsonPath("$.receipts.length()").value(0)).andExpect(jsonPath("$.lines[0].tracking").value("BATCH"));

        String arrived = withLots(take(line, "10"), "B1/6/" + day(90), "B2/4");
        receiveOrder(id, "g1", arrived).andExpect(status().isCreated()).andExpect(jsonPath("$.lines[0].lots[0].code").value("B1"));
        receiveOrder(id, "g1", withLots(take(line, "10"), "B2/4", "b1/6/" + day(90))).andExpect(status().isOk());
        refused(receiveOrder(id, "g1", withLots(take(line, "10"), "B1/5/" + day(90), "B2/5")), 409, "idempotency_conflict");
        receiveOrder(id, "g2", withLots(take(line, "5"), "B1/5")).andExpect(status().isCreated());

        refused(back(id, 1, "RETURN", "1", "B2/1"), 400, "lot_not_in_receipt");      // B2 came with the first receipt
        refused(back(id, 0, "RETURN", "7", "B1/7"), 409, "over_return");
        refused(back(id, 0, "RETURN", "2", "B1/1"), 400, "lots_mismatch");
        back(id, 0, "RETURN", "4", "B1/4").andExpect(status().isCreated()).andExpect(jsonPath("$.lines[0].lots[0].quantity").value("4"));
        refused(back(id, 0, "CORRECTION", "3", "B1/3"), 409, "over_return");          // 2 of the first receipt's B1 are left
        back(id, 0, "CORRECTION", "3", "B1/2", "B2/1").andExpect(status().isCreated());
        order(id).andExpect(jsonPath("$.receipts[0].lines[0].lots[0].returnableQuantity").value("0"))
                .andExpect(jsonPath("$.receipts[0].lines[0].lots[1].returnableQuantity").value("3"))
                .andExpect(jsonPath("$.receipts[1].lines[0].lots[0].returnableQuantity").value("5"));
        assertThat(inStock(tracked, w1)).containsExactly("B1/5", "B2/3");
        expectValue(tracked, "8", "7.00", "56.00");
    }

    @Test
    void aMistypedSerialNumberIsCorrectedAndReceivedAgain() throws Exception {
        String laptop = createProduct("LAP-1", "Laptop", kg, "GOODS", "SERIAL");
        refused(call(post(orders(company1)), buyer, tenantA,
                orderJson(key(), line(laptop, "1.5", "100", "0"))), 400, "too_many_decimals");
        String id = approved(line(laptop, "2", "100", "0"));
        receiveOrder(id, "g1", withLots(take(lineId(id, 0), "2"), "SN-1", "SN-3")).andExpect(status().isCreated());
        back(id, 0, "CORRECTION", "1", "SN-3").andExpect(status().isCreated());
        refused(back(id, 0, "CORRECTION", "1", "SN-3"), 409, "over_return");
        receiveOrder(id, "g2", withLots(take(lineId(id, 0), "1"), "SN-2")).andExpect(status().isCreated());
        order(id).andExpect(jsonPath("$.status").value("RECEIVED"));
        assertThat(inStock(laptop, w1)).containsExactly("SN-1/1.000", "SN-2/1.000");
    }
}
