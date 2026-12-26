package com.stanford.erp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** What a count may not take: goods that are promised to a sales order. */
@AutoConfigureMockMvc
class StockCountReservedTest extends SalesTestSupport {

    @Test
    void aCountCannotTakeWhatIsPromisedToAnOrder() throws Exception {
        Actor counter = member(tenantA, "inventory.count.read", "inventory.count.record");
        Actor approver = member(tenantA, "inventory.count.read", "inventory.count.approve");
        receive(widget, w1, "10");
        String order = confirmed(line(widget, "9", null, "0"));

        String count = idOf(call(post(api("stock-counts")), counter, tenantA,
                "{\"warehouseId\":\"" + w1 + "\",\"reason\":\"Check\",\"idempotencyKey\":\"k\"}"));
        String path = api("stock-counts/" + count);
        String lineId = JsonPath.read(call(get(path + "/lines"), counter, tenantA, null).andReturn().getResponse().getContentAsString(),
                "$.items[0].id");
        call(put(path + "/lines/" + lineId), counter, tenantA, "{\"counted\":\"8\",\"version\":0}").andExpect(status().isOk())
                .andExpect(jsonPath("$.problem").value("RESERVED"));
        call(post(path + "/submit"), counter, tenantA, "{\"version\":0}").andExpect(status().isOk());
        call(post(path + "/approve"), approver, tenantA, "{\"version\":1}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("stock_reserved"));
        expectStock(widget, "10", "9", "1");

        act(order, "cancel", ",\"reason\":\"Cannot deliver\"").andExpect(status().isOk());
        call(post(path + "/approve"), approver, tenantA, "{\"version\":1}").andExpect(status().isOk());
        expectStock(widget, "8", "0", "8");
    }
}
