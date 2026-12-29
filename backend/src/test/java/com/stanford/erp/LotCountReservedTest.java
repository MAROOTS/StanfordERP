package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** A count of batches while orders hold some of the product. */
@AutoConfigureMockMvc
class LotCountReservedTest extends SalesTestSupport {

    @Test
    void expiredStockDoesNotCoverWhatOrdersHold() throws Exception {
        Actor all = member(tenantA, "inventory.count.read", "inventory.count.record", "inventory.count.approve", "inventory.settings.manage");
        call(put(api("inventory/settings")), all, tenantA, "{\"allowSelfCountApproval\":true,\"version\":0}").andExpect(status().isOk());
        receiveLots(tracked, w1, "5", "GOOD/5/" + day(9));
        receiveLots(tracked, w1, "5", "GONE/5/" + day(-9));
        confirmed(line(tracked, "4", "5", "0"));

        String id = idOf(call(post(api("stock-counts")), all, tenantA, StockCountTestSupport.startJson(w1, "c1")));
        String sheet = api("stock-counts/" + id);
        count(all, sheet, "GONE", "1");                                           // 4 of the expired are missing: no harm done
        call(get(sheet), all, tenantA, null).andExpect(jsonPath("$.problems").value(0));
        count(all, sheet, "GOOD", "3");                                           // 2 good ones too: an order needs 4
        assertThat(field(all, sheet, "GOOD", "problem")).isEqualTo("RESERVED");
        assertThat(field(all, sheet, "GONE", "problem")).isNull();
        call(post(sheet + "/submit"), all, tenantA, "{\"version\":0}").andExpect(status().isOk());
        refused(call(post(sheet + "/approve"), all, tenantA, "{\"version\":1}"), 409, "stock_reserved");
        call(post(sheet + "/send-back"), all, tenantA, "{\"version\":1,\"reason\":\"again\"}").andExpect(status().isOk());
        count(all, sheet, "GOOD", "4");
        call(post(sheet + "/submit"), all, tenantA, "{\"version\":2}").andExpect(status().isOk());
        call(post(sheet + "/approve"), all, tenantA, "{\"version\":3}").andExpect(status().isOk());
        expectStock(tracked, "5", "4", "0");
    }

    private Object field(Actor who, String sheet, String lot, String name) throws Exception {
        String body = call(get(sheet + "/lines"), who, tenantA, null).andReturn().getResponse().getContentAsString();
        return JsonPath.<List<Map<String, Object>>>read(body, "$.items[?(@.lotCode=='" + lot + "')]").getFirst().get(name);
    }

    private void count(Actor who, String sheet, String lot, String counted) throws Exception {
        call(put(sheet + "/lines/" + field(who, sheet, lot, "id")), who, tenantA,
                StockCountTestSupport.quantity(counted, (Integer) field(who, sheet, lot, "version"))).andExpect(status().isOk());
    }
}
