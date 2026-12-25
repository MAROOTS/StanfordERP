package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.ResultActions;

@AutoConfigureMockMvc
class ValuationApiTest extends StockTestSupport {

    private ResultActions send(String path, String json) throws Exception {
        return call(post(stock(company1, path)), admin, tenantA, json);
    }

    private ResultActions revalue(String product, String cost, String note) throws Exception {
        return send("valuation/" + product + "/revaluation", "{\"unitCost\":\"" + cost + "\",\"note\":\"" + note + "\"}");
    }

    @Test
    void everyKindOfMovementKeepsTheMovingAverage() throws Exception {
        send("receipts", costing(move(widget, w1, "10", null, null), "100")).andExpect(status().isCreated());
        send("receipts", costing(move(widget, w2, "10", null, null), "130")).andExpect(status().isCreated());
        expectValue(widget, "20", "115.00", "2300.00");                              // one average across warehouses
        send("issues", move(widget, w1, "5", null, null)).andExpect(status().isCreated());
        expectValue(widget, "15", "115.00", "1725.00");
        send("transfers", transferJson(widget, w2, w1, "4", null)).andExpect(status().isCreated());
        expectValue(widget, "15", "115.00", "1725.00");
        send("adjustments", move(widget, w1, "1", "Found", null)).andExpect(status().isCreated());
        send("adjustments", move(widget, w1, "-2", "Broken", null)).andExpect(status().isCreated());
        expectValue(widget, "14", "115.00", "1610.00");
        send("adjustments", costing(move(widget, w1, "1", "Found, new", null), "40")).andExpect(status().isCreated());
        expectValue(widget, "15", "110.00", "1650.00");

        valuation("/" + widget + "/entries").andExpect(jsonPath("$.items.length()").value(6))   // the transfer has none
                .andExpect(jsonPath("$.items[0].entryNo").value(6)).andExpect(jsonPath("$.items[0].value").value("40.00"))
                .andExpect(jsonPath("$.items[3].movementType").value("ISSUE")).andExpect(jsonPath("$.items[3].value").value("-575.00"))
                .andExpect(jsonPath("$.items[3].valueAfter").value("1725.00"));
        receive(flour, w1, "2.5");
        valuation("").andExpect(jsonPath("$.total").value("1675.00")).andExpect(jsonPath("$.currency").value("KES"));
        valuation("?q=flour").andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.total").value("1675.00"));
    }

    @Test
    void aLateEntryNeverChangesWhatWasAlreadyCosted() throws Exception {
        send("receipts", costing(move(widget, w1, "10", null, null), "100")).andExpect(status().isCreated());
        send("issues", move(widget, w1, "5", null, null)).andExpect(status().isCreated());
        String lastMonth = Instant.now().minus(30, ChronoUnit.DAYS).toString();
        send("receipts", costing(move(widget, w1, "5", null, null), "200").replace("}", ",\"occurredAt\":\"" + lastMonth + "\"}"))
                .andExpect(status().isCreated());
        valuation("/" + widget + "/entries").andExpect(jsonPath("$.items[1].value").value("-500.00"))
                .andExpect(jsonPath("$.items[0].value").value("1000.00"));
        expectValue(widget, "10", "150.00", "1500.00");
    }

    @Test
    void aCostIsNeededOnlyWhenNoneIsKnownAndNeverForStockGoingOut() throws Exception {
        send("receipts", move(widget, w1, "5", null, null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unit_cost_required"));
        send("adjustments", move(widget, w1, "5", "Found", null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unit_cost_required"));
        assertThat(onHand(widget, w1)).isEqualTo("none");                            // refused as a whole
        send("receipts", costing(move(widget, w1, "5", null, null), "0")).andExpect(status().isCreated());   // free samples
        expectValue(widget, "5", "0.00", "0.00");
        send("issues", costing(move(widget, w1, "1", null, null), "3")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unit_cost_not_allowed"));
        send("adjustments", costing(move(widget, w1, "-1", "x", null), "3")).andExpect(jsonPath("$.error").value("unit_cost_not_allowed"));
        for (String bad : new String[] {"-1", "0.1234567", "1000000000000"}) {
            send("receipts", costing(move(widget, w1, "1", null, null), bad)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("invalid_unit_cost"));
        }
    }

    @Test
    void aRetryMustCarryTheSameCost() throws Exception {
        String request = move(widget, w1, "5", null, "r-1");
        send("receipts", costing(request, "10")).andExpect(status().isCreated());
        send("receipts", costing(request, "10.00")).andExpect(status().isOk());
        send("receipts", costing(request, "11")).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("idempotency_conflict"));
        send("receipts", request).andExpect(status().isConflict());
        expectValue(widget, "5", "10.00", "50.00");
    }

    @Test
    void revaluingChangesTheValueWithAReasonAndIsAudited() throws Exception {
        revalue(widget, "5", "Nothing here").andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("nothing_on_hand"));
        receive(widget, w1, "8");
        revalue(widget, "7.5", "Water damage").andExpect(status().isOk()).andExpect(jsonPath("$.value").value("60.00"));
        revalue(widget, "7.5", "Water damage").andExpect(status().isOk());
        revalue(widget, "7.5", " ").andExpect(status().isBadRequest());
        revalue(widget, "-1", "No").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_unit_cost"));
        expectValue(widget, "8", "7.50", "60.00");
        valuation("/" + widget + "/entries").andExpect(jsonPath("$.items.length()").value(2))   // the repeat added nothing
                .andExpect(jsonPath("$.items[0].kind").value("REVALUATION")).andExpect(jsonPath("$.items[0].value").value("-20.00"))
                .andExpect(jsonPath("$.items[0].note").value("Water damage"));
        call(get("/api/v1/audit-events?entityType=stock"), admin, tenantA, null).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].action").value("stock.revalued"));
    }

    @Test
    void costsHaveTheirOwnPermissionsAndStayInTheirTenant() throws Exception {
        receive(widget, w1, "8");
        Actor storeman = member(tenantA, "inventory.stock.read", "inventory.stock.post", "inventory.stock.adjust");
        Actor reader = member(tenantA, "inventory.cost.read");
        String base = stock(company1, "valuation");
        String body = "{\"unitCost\":\"1\",\"note\":\"x\"}";
        for (String path : new String[] {"", "/reconciliation", "/" + widget + "/entries"}) {
            call(get(base + path), storeman, tenantA, null).andExpect(status().isForbidden());
            call(get(base + path), reader, tenantA, null).andExpect(status().isOk());
            call(get(base + path), adminB, tenantB, null).andExpect(status().isNotFound());
        }
        call(post(base + "/" + widget + "/revaluation"), reader, tenantA, body).andExpect(status().isForbidden());
        call(post(stock(companyB, "valuation/" + widget + "/revaluation")), adminB, tenantB, body).andExpect(status().isNotFound());
        call(get(stock(company2, "valuation/" + widget + "/entries")), admin, tenantA, null).andExpect(status().isNotFound());
    }

    /** Works every value out again from nothing but the quantity ledger, with its own arithmetic. */
    @Test
    void rebuildingFromTheLedgerReproducesEveryValue() throws Exception {
        Random random = new Random(15);
        for (int i = 0; i < 60; i++) {
            String warehouse = random.nextBoolean() ? w1 : w2;
            String quantity = new BigDecimal(1 + random.nextInt(9000)).movePointLeft(3).toPlainString();
            switch (i < 4 ? 0 : random.nextInt(5)) {
                case 0, 1 -> send("receipts", costing(move(flour, warehouse, quantity, null, null),
                        new BigDecimal(1 + random.nextInt(99999)).movePointLeft(3).toPlainString())).andExpect(status().isCreated());
                case 2 -> send("adjustments", move(flour, warehouse, quantity, "Count", null)).andExpect(status().isCreated());
                case 3 -> send("transfers", transferJson(flour, warehouse, warehouse.equals(w1) ? w2 : w1, quantity, null));
                default -> send("issues", move(flour, warehouse, quantity, null, null));    // may be refused, which must cost nothing
            }
        }
        rebuild();
    }

    private void rebuild() throws Exception {
        List<Map<String, Object>> rows = asContext(admin.userId(), tenantA, () -> jdbc.queryForList("""
                select m.quantity, m.unit_cost, e.value, e.value_after from inventory.stock_movements m
                join inventory.stock_value_entries e on e.movement_id = m.id
                where m.product_id = ? and m.transfer_id is null order by e.entry_no""", UUID.fromString(flour)));
        assertThat(rows.size()).isGreaterThan(20);
        BigDecimal held = BigDecimal.ZERO;
        BigDecimal worth = BigDecimal.ZERO;
        for (Map<String, Object> row : rows) {
            BigDecimal quantity = (BigDecimal) row.get("quantity");
            BigDecimal cost = (BigDecimal) row.get("unit_cost");
            BigDecimal value = cost != null ? quantity.multiply(cost).setScale(2, RoundingMode.HALF_UP)
                    : worth.multiply(quantity).divide(held, 2, RoundingMode.HALF_UP);
            held = held.add(quantity);
            worth = worth.add(value);
            assertThat((BigDecimal) row.get("value")).isEqualByComparingTo(value);
            assertThat((BigDecimal) row.get("value_after")).isEqualByComparingTo(worth);
        }
        expectValuesConsistent();
    }

    @Test
    void parallelMovementsOfOneProductAreCostedOneAfterAnother() throws Exception {
        receive(flour, w1, "100");
        receive(flour, w2, "100");
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            String warehouse = i % 2 == 0 ? w1 : w2;
            String cost = String.valueOf(5 + i);
            String body = i % 3 == 0 ? costing(move(flour, warehouse, "3.333", null, null), cost) : move(flour, warehouse, "1.7", null, null);
            String path = i % 3 == 0 ? "receipts" : "issues";
            jobs.add(i % 8 == 7 ? () -> revalue(flour, cost, "Race").andReturn().getResponse().getStatus()
                    : () -> send(path, body).andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = inParallel(jobs);
        assertThat(count(statuses, 201)).isEqualTo(21);
        assertThat(count(statuses, 200)).isEqualTo(3);
        expectValuesConsistent();
    }
}
