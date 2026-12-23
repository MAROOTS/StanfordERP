package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

@AutoConfigureMockMvc
class SalesOrderApiTest extends SalesTestSupport {

    private static final String REASON = ",\"reason\":\"Changed their mind\"";

    @Test
    void aDraftTakesListPricesUnlessOneIsGiven() throws Exception {
        String id = draft(line(widget, "3", null, "16"), line(widget, "1", "20", "0"));
        order(id).andExpect(jsonPath("$.number").value(startsWith("SO-"))).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.lines[0].unitPrice").value("25.00")).andExpect(jsonPath("$.lines[1].unitPrice").value("20.00"))
                .andExpect(jsonPath("$.total").value("107.00")).andExpect(jsonPath("$.deliveryAddress").value("1 Main St"));
        setPrice(retail, widget, "30");
        order(id).andExpect(jsonPath("$.lines[0].unitPrice").value("25.00"));   // the price was copied

        call(post(api("sales-orders")), seller, tenantA, orderJson(key(), line(flour, "1", null, "0")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("price_required"));
        // The list is in KES, so it says nothing about a price in dollars.
        call(post(api("sales-orders")), seller, tenantA, orderJson(key() + ",\"currency\":\"USD\",\"exchangeRate\":\"129\"", line(widget, "1", null, "0")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("price_required"));
        call(post(api("sales-orders")), seller, tenantA, orderJson(key() + ",\"currency\":\"USD\"", line(widget, "1", "1", "0")))
                .andExpect(jsonPath("$.error").value("exchange_rate_required"));
    }

    @Test
    void confirmingReservesWhatIsFreeAndBackordersTheRest() throws Exception {
        receive(widget, w1, "10");
        String first = confirmed(line(widget, "6", null, "0"));
        expectLine(first, "CONFIRMED", "0", "6", "0");
        String second = confirmed(line(widget, "7", null, "0"));
        expectLine(second, "CONFIRMED", "0", "4", "3");
        expectStock(widget, "10", "10", "0");

        call(get(api("sales-orders") + "?backordered=true"), seller, tenantA, null).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(second)).andExpect(jsonPath("$.items[0].backordered").value(true));

        reserve(second).andExpect(status().isOk());
        expectLine(second, "CONFIRMED", "0", "4", "3");           // nothing new to take
        receive(widget, w1, "5");
        reserve(second).andExpect(status().isOk());
        expectLine(second, "CONFIRMED", "0", "7", "0");
        reserve(second).andExpect(status().isOk());
        expectStock(widget, "15", "13", "2");                      // repeating it took nothing more
        call(get(api("sales-orders") + "?backordered=true"), seller, tenantA, null).andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void reservedStockCannotLeaveAnyOtherWay() throws Exception {
        receive(widget, w1, "10");
        confirmed(line(widget, "8", null, "0"));
        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w1, "3", null, null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("stock_reserved"));
        call(post(stock(company1, "adjustments")), admin, tenantA, move(widget, w1, "-3", "Lost", null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("stock_reserved"));
        call(post(stock(company1, "transfers")), admin, tenantA, transferJson(widget, w1, w2, "3", null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("stock_reserved"));
        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w1, "11", null, null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("insufficient_stock"));
        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w1, "2", null, null)).andExpect(status().isCreated());
        expectStock(widget, "8", "8", "0");
    }

    @Test
    void shipmentsUseReservedStockUntilTheOrderIsDone() throws Exception {
        receive(widget, w1, "5");
        String id = confirmed(line(widget, "8", null, "0"));
        String line = read(id, "$.lines[0].id");
        ship(id, "a", take(line, "6")).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("not_reserved"));
        ship(id, "a", take(line, "3")).andExpect(status().isCreated()).andExpect(jsonPath("$.number").value(endsWith("-00001")));
        expectLine(id, "PARTIALLY_SHIPPED", "3", "2", "3");
        expectStock(widget, "2", "2", "0");
        act(id, "cancel", REASON).andExpect(status().isConflict());

        receive(widget, w1, "3");
        reserve(id).andExpect(status().isOk());
        ship(id, "b", take(line, "5")).andExpect(status().isCreated());
        expectLine(id, "SHIPPED", "8", "0", "0");
        expectStock(widget, "0", "0", "0");
        reserve(id).andExpect(status().isConflict());
        ship(id, "c", take(line, "1")).andExpect(status().isConflict());

        call(get(stock(company1, "movements")), admin, tenantA, null).andExpect(jsonPath("$.items[0].type").value("ISSUE"))
                .andExpect(jsonPath("$.items[0].sourceType").value("SHIPMENT")).andExpect(jsonPath("$.items[0].quantity").value("-5"));
        Integer untraceable = asContext(seller.userId(), tenantA, () -> jdbc.queryForObject("""
                select count(*) from sales.shipment_lines s
                join sales.sales_order_lines l on l.id = s.order_line_id
                left join inventory.stock_movements m on m.source_line_id = s.id and m.source_id = s.shipment_id
                     and m.product_id = l.product_id and m.quantity = -s.quantity
                where m.id is null""", Integer.class));
        assertThat(untraceable).isZero();
    }

    @Test
    void cancellingOrClosingLetsGoOfTheStock() throws Exception {
        receive(widget, w1, "10");
        String cancelled = confirmed(line(widget, "4", null, "0"), line(widget, "2", null, "0"));
        expectStock(widget, "10", "6", "4");
        act(cancelled, "close", REASON).andExpect(status().isConflict());
        act(cancelled, "cancel", REASON).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        expectStock(widget, "10", "0", "10");

        String closed = confirmed(line(widget, "9", null, "0"));
        ship(closed, "x", take(read(closed, "$.lines[0].id"), "5")).andExpect(status().isCreated());
        act(closed, "close", REASON).andExpect(status().isOk());
        expectLine(closed, "CLOSED", "5", "0", "0");
        expectStock(widget, "5", "0", "5");
    }

    @Test
    void quotationsAreFrozenExpireAndCanBeRevised() throws Exception {
        String id = widgets("2");
        act(id, "quote", ",\"validUntil\":\"2020-01-01\"").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_valid_until"));
        String until = ",\"validUntil\":\"" + LocalDate.now().plusDays(30) + "\"";
        act(id, "quote", until).andExpect(status().isOk()).andExpect(jsonPath("$.quoteNumber").value(endsWith("-00001")));
        call(put(api("sales-orders/" + id)), seller, tenantA, orderJson("\"version\":1", line(widget, "1", "1", "0")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("invalid_order_status"));
        act(id, "revise", "").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.quoteNumber").isEmpty());
        call(put(api("sales-orders/" + id)), seller, tenantA, orderJson("\"version\":2", line(widget, "1", "1", "0"))).andExpect(status().isOk());
        act(id, "quote", until).andExpect(jsonPath("$.quoteNumber").value(endsWith("-00002")));
        act(id, "confirm", "").andExpect(status().isOk()).andExpect(jsonPath("$.quoteNumber").value(endsWith("-00002")));

        String late = widgets("1");
        act(late, "quote", until).andExpect(status().isOk());
        asContext(seller.userId(), tenantA, () -> jdbc.update("update sales.sales_orders set valid_until = current_date - 2 where id = ?::uuid", late));
        act(late, "confirm", "").andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("quote_expired"));
    }

    @Test
    void archivedCustomersCannotOrderAndStaleVersionsAreRefused() throws Exception {
        String id = widgets("1");
        call(post(api("sales-orders/" + id + "/confirm")), seller, tenantA, "{\"version\":9}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("stale_version"));
        call(put(api("customers/" + customer)), seller, tenantA,
                "{\"name\":\"C\",\"paymentTermsDays\":0,\"status\":\"ARCHIVED\",\"version\":0}").andExpect(status().isOk());
        act(id, "confirm", "").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("customer_archived"));
        call(post(api("sales-orders")), seller, tenantA, orderJson(key(), line(widget, "1", "1", "0"))).andExpect(status().isBadRequest());
    }

    @Test
    void retriesReturnTheOriginal() throws Exception {
        receive(widget, w1, "10");
        String key = key();
        String id = idOf(call(post(api("sales-orders")), seller, tenantA, orderJson(key, line(widget, "5", "1", "0"))));
        call(post(api("sales-orders")), seller, tenantA, orderJson(key, line(widget, "5.0", "1.00", "0"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
        call(post(api("sales-orders")), seller, tenantA, orderJson(key, line(widget, "6", "1", "0"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("idempotency_conflict"));
        act(id, "confirm", "").andExpect(status().isOk());
        String line = read(id, "$.lines[0].id");
        ship(id, "s", take(line, "5")).andExpect(status().isCreated());
        ship(id, "s", take(line, "5")).andExpect(status().isOk());
        ship(id, "s", take(line, "4")).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("idempotency_conflict"));
        assertThat(onHand(widget, w1)).isEqualTo("5");
    }

    @Test
    void everyActionChecksPermissionTenantAndCompany() throws Exception {
        receive(widget, w1, "10");
        String id = confirmed(line(widget, "1", null, "0"));
        String line = read(id, "$.lines[0].id");
        Actor reader = member(tenantA, "sales.order.read");
        Actor intruder = member(tenantB, SELLER);
        String shipment = "{\"idempotencyKey\":\"i\",\"lines\":[" + take(line, "1") + "]}";
        call(get(api("sales-orders/" + id)), reader, tenantA, null).andExpect(status().isOk());
        call(post(api("sales-orders")), reader, tenantA, orderJson(key(), line(widget, "1", "1", "0"))).andExpect(status().isForbidden());
        for (String action : new String[] {"quote", "revise", "confirm", "reserve", "cancel", "close", "shipments"}) {
            String body = switch (action) {
                case "shipments" -> shipment;
                case "quote" -> "{\"version\":1,\"validUntil\":\"2099-01-01\"}";
                default -> "{\"version\":1" + REASON + "}";
            };
            call(post(api("sales-orders/" + id + "/" + action)), reader, tenantA, body).andExpect(status().isForbidden());
            call(post("/api/v1/companies/" + companyB + "/sales-orders/" + id + "/" + action), intruder, tenantB, body).andExpect(status().isNotFound());
            call(post("/api/v1/companies/" + company2 + "/sales-orders/" + id + "/" + action), seller, tenantA, body).andExpect(status().isNotFound());
        }
        call(post("/api/v1/companies/" + company2 + "/sales-orders"), seller, tenantA, orderJson(key(), line(widget, "1", "1", "0")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unknown_customer"));
        expectStock(widget, "10", "1", "9");
    }
}
