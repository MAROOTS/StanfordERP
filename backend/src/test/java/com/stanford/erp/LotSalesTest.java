package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Orders reserve a quantity; the shipment names the batches or serial numbers. Expired stock takes no part in either. */
@AutoConfigureMockMvc
class LotSalesTest extends SalesTestSupport {

    private String ordered(String quantity) throws Exception {
        return confirmed(line(tracked, quantity, "5", "0"));
    }

    private ResultActions issue(String quantity, String... lots) throws Exception {
        return call(post(stock(company1, "issues")), admin, tenantA, withLots(move(tracked, w1, quantity, null, null), lots));
    }

    private void expire(String code, LocalDate on) throws Exception {
        String body = call(get(stock(company1, "lots") + "?q=" + code), admin, tenantA, null).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.items[0].id");
        Integer version = JsonPath.read(body, "$.items[0].version");
        call(put(stock(company1, "lots/" + id + "/expiry")), admin, tenantA,
                "{\"expiresOn\":\"" + on + "\",\"reason\":\"test\",\"version\":" + version + "}").andExpect(status().isNoContent());
    }

    @Test
    void aShipmentNamesWhatLeavesSoonestToExpireFirst() throws Exception {
        receiveLots(tracked, w1, "9", "LATE/4/" + day(90), "SOON/3/" + day(5), "NEVER/2");
        receiveLots(tracked, w1, "5", "GONE/5/" + day(-2));
        String id = ordered("12");
        expectLine(id, "CONFIRMED", "0", "9", "3");                               // the expired 5 were not promised
        order(id).andExpect(jsonPath("$.lines[0].availableQuantity").value("0")).andExpect(jsonPath("$.lines[0].tracking").value("BATCH"));

        String line = read(id, "$.lines[0].id");
        call(get(api("sales-orders/" + id + "/lines/" + line + "/lots")), seller, tenantA, null).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].code").value(org.hamcrest.Matchers.contains("SOON", "LATE", "NEVER")));
        call(get(api("sales-orders/" + id + "/lines/" + line + "/lots")), member(tenantA, "sales.order.read"), tenantA, null)
                .andExpect(status().isForbidden());

        refused(ship(id, "s0", take(line, "4")), 400, "lots_required");
        refused(ship(id, "s0", withLots(take(line, "4"), "GONE/4")), 409, "lot_expired");
        refused(ship(id, "s0", withLots(take(line, "4"), "SOON/4")), 409, "lot_not_in_stock");
        String json = withLots(take(line, "4"), "SOON/3", "LATE/1");
        ship(id, "s1", json).andExpect(status().isCreated()).andExpect(jsonPath("$.lines[0].lots[0].code").value("SOON"))
                .andExpect(jsonPath("$.lines[0].lots[1].quantity").value("1"));
        ship(id, "s1", json).andExpect(status().isOk());
        refused(ship(id, "s1", json.replace("LATE", "NEVER")), 409, "idempotency_conflict");
        expectLine(id, "PARTIALLY_SHIPPED", "4", "5", "3");
        expectStock(tracked, "10", "5", "0");
        assertThat(inStock(tracked, w1)).containsExactly("GONE/5", "LATE/3", "NEVER/2");
    }

    @Test
    void goodStockPromisedToAnOrderCannotLeaveOtherwise() throws Exception {
        receiveLots(tracked, w1, "5", "GOOD/5/" + day(50));
        receiveLots(tracked, w1, "4", "GONE/4/" + day(-1));
        String id = ordered("3");
        issue("2", "GOOD/2").andExpect(status().isCreated());
        refused(issue("1", "GOOD/1"), 409, "stock_reserved");                     // 7 on hand, but only 3 of them good
        refused(call(post(stock(company1, "transfers")), admin, tenantA, withLots(transferJson(tracked, w1, w2, "1", null), "GOOD/1")),
                409, "stock_reserved");
        issue("4", "GONE/4").andExpect(status().isCreated());                     // throwing expired stock away is fine
        expectStock(tracked, "3", "3", "0");

        expire("GOOD", day(-1));                                                  // promised, then expired on the shelf
        refused(ship(id, "s1", withLots(take(read(id, "$.lines[0].id"), "3"), "GOOD/3")), 409, "lot_expired");
        expectStock(tracked, "3", "3", "-3");
        receiveLots(tracked, w1, "3", "FRESH/3/" + day(60));                      // a new delivery takes its place
        ship(id, "s1", withLots(take(read(id, "$.lines[0].id"), "3"), "FRESH/3")).andExpect(status().isCreated());
        expectLine(id, "SHIPPED", "3", "0", "0");
        expectStock(tracked, "3", "0", "0");
    }

    /** What decides is the day the goods left, not the day somebody typed it in. */
    @Test
    void aLateEntryMayNameABatchThatWasStillGood() throws Exception {
        receiveLots(tracked, w1, "3", "B1/3/" + day(1));
        String id = ordered("3");
        expire("B1", day(-1));
        String line = withLots(take(read(id, "$.lines[0].id"), "3"), "B1/3");
        call(post(api("sales-orders/" + id + "/shipments")), seller, tenantA, "{\"idempotencyKey\":\"late\",\"shippedAt\":\"" + day(-1)
                + "T09:00:00Z\",\"lines\":[" + line + "]}").andExpect(status().isCreated());
        expectStock(tracked, "0", "0", "0");
    }
}
