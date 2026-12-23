package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Year;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

@AutoConfigureMockMvc
class PurchaseOrderApiTest extends PurchasingTestSupport {

    @Test
    void aDraftIsNumberedAndItsTotalsAreExact() throws Exception {
        int year = Year.now(ZoneId.of("Africa/Nairobi")).getValue();
        String id = draft(line(widget, "3", "33.335", "16"), line(flour, "0.5", "10", "0"));
        order(id)
                .andExpect(jsonPath("$.number").value("PO-" + year + "-00001"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.currency").value("KES"))
                .andExpect(jsonPath("$.exchangeRate").value("1"))
                .andExpect(jsonPath("$.lines[0].netAmount").value("100.01"))    // 100.005 rounds half up
                .andExpect(jsonPath("$.lines[0].taxAmount").value("16.00"))
                .andExpect(jsonPath("$.lines[1].quantity").value("0.500"))
                .andExpect(jsonPath("$.netTotal").value("105.01"))
                .andExpect(jsonPath("$.total").value("121.01"));
        String second = draft(line(widget, "1", "1", "0"));
        order(second).andExpect(jsonPath("$.number").value("PO-" + year + "-00002"));
        assertThat(onHand(widget, w1)).isEqualTo("none");   // ordering moves nothing
    }

    @Test
    void foreignCurrencyNeedsARateAndCostsAreKeptInBaseCurrency() throws Exception {
        supplier = createSupplier("USCO", "USD");
        call(post(orders(company1)), buyer, tenantA, orderJson(key(), line(widget, "10", "2.50", "0")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("exchange_rate_required"));
        String id = idOf(call(post(orders(company1)), buyer, tenantA,
                orderJson(key() + ",\"exchangeRate\":\"129.25\"", line(widget, "10", "2.50", "16"))));
        order(id).andExpect(jsonPath("$.currency").value("USD")).andExpect(jsonPath("$.total").value("29.00"))
                .andExpect(jsonPath("$.baseTotal").value("3748.25"));
        approve(manager, id).andExpect(status().isOk());
        receiveOrder(id, "usd", take(lineId(id, 0), "10")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines[0].unitCost").value("323.125"));   // 2.50 x 129.25, tax excluded

        call(post(orders(company1)), buyer, tenantA,
                orderJson(key() + ",\"currency\":\"ZZZ\",\"exchangeRate\":\"1\"", line(widget, "1", "1", "0")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_currency"));
    }

    @Test
    void contentIsValidated() throws Exception {
        String[][] cases = {
                {line(widget, "0", "1", "0"), "invalid_quantity"},
                {line(widget, "1.5", "1", "0"), "too_many_decimals"},
                {line(widget, "1", "-1", "0"), "invalid_price"},
                {line(widget, "1", "1", "101"), "invalid_tax"},
                {line(service, "1", "1", "0"), "not_stockable"},
                {line(tracked, "1", "1", "0"), "tracking_not_supported"},
                {line(UUID.randomUUID().toString(), "1", "1", "0"), "unknown_product"}};
        for (String[] c : cases) {
            call(post(orders(company1)), buyer, tenantA, orderJson(key(), c[0]))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(c[1]));
        }
        call(post(orders(company1)), buyer, tenantA, orderJson(key())).andExpect(status().isBadRequest());
        call(post(orders(company1)), buyer, tenantA, orderJson(
                key() + ",\"orderDate\":\"2026-05-02\",\"expectedDate\":\"2026-05-01\"", line(widget, "1", "1", "0")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_expected_date"));
        String good = draft(line(widget, "1", "1", "0"));
        assertThat(PurchaseOrderApiTest.this.<String>read(good, "$.number")).endsWith("-00001");  // refusals left no gap
    }

    @Test
    void draftsAreEditableWithTheRightVersionAndApprovedOrdersAreNot() throws Exception {
        String id = draft(line(widget, "5", "10", "0"));
        String path = orders(company1) + "/" + id;
        call(put(path), buyer, tenantA, orderJson("\"version\":0", line(flour, "2", "7", "0")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lines.length()").value(1))
                .andExpect(jsonPath("$.lines[0].sku").value("FLR-1")).andExpect(jsonPath("$.total").value("14.00"));
        call(put(path), buyer, tenantA, orderJson("\"version\":0", line(widget, "1", "1", "0")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("stale_version"));
        call(post(path + "/approve"), manager, tenantA, "{\"version\":0}")   // approving what they did not see
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("stale_version"));
        approve(manager, id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        call(put(path), buyer, tenantA, orderJson("\"version\":2", line(widget, "1", "1", "0")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("invalid_order_status"));
    }

    @Test
    void whoeverPreparedAnOrderCannotApproveIt() throws Exception {
        grantPermissions(tenantA, buyer.userId(), "procurement.order.approve");
        String own = draft(line(widget, "1", "1", "0"));
        order(own).andExpect(jsonPath("$.approvable").value(false));
        approve(buyer, own).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("self_approval"));

        // Rewriting someone else's draft counts as preparing it.
        call(put(orders(company1) + "/" + own), manager, tenantA, orderJson("\"version\":0", line(widget, "9", "9", "0")))
                .andExpect(status().isOk());
        approve(manager, own).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("self_approval"));
    }

    @Test
    void selfApprovalIsPossibleOnlyWhenTheCompanyAllowsItAndIsRecorded() throws Exception {
        grantPermissions(tenantA, buyer.userId(), "procurement.order.approve");
        String id = draft(line(widget, "1", "1", "0"));
        settings(true, "0", 0);
        approve(buyer, id).andExpect(status().isOk()).andExpect(jsonPath("$.selfApproved").value(true));
        call(get("/api/v1/audit-events?size=100"), admin, tenantA, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.action=='purchase_order.approved')].summary.after.selfApproved").value(true))
                .andExpect(jsonPath("$.items[?(@.action=='purchasing_settings.updated')]").exists());
    }

    @Test
    void partialThenFullReceiptMovesStockAndTheOrder() throws Exception {
        String id = approved(line(widget, "10", "5", "16"), line(flour, "2.5", "3", "0"));
        String l1 = lineId(id, 0);
        String l2 = lineId(id, 1);
        receiveOrder(id, "r1", take(l1, "4")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines[0].unitCost").value("5"));
        order(id).andExpect(jsonPath("$.status").value("PARTIALLY_RECEIVED"))
                .andExpect(jsonPath("$.lines[0].receivedQuantity").value("4"))
                .andExpect(jsonPath("$.lines[0].outstandingQuantity").value("6"));
        end("cancel", id).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("invalid_order_status"));
        receiveOrder(id, "r2", take(l2, "2.5"), take(l1, "6")).andExpect(status().isCreated());
        order(id).andExpect(jsonPath("$.status").value("RECEIVED")).andExpect(jsonPath("$.receipts.length()").value(2));

        assertThat(onHand(widget, w1)).isEqualTo("10");
        assertThat(onHand(flour, w1)).isEqualTo("2.500");
        call(get(stock(company1, "reconciliation")), admin, tenantA, null).andExpect(jsonPath("$.consistent").value(true));
        String receipt = read(id, "$.receipts[0].id");
        call(get(stock(company1, "movements") + "?productId=" + widget), admin, tenantA, null)
                .andExpect(jsonPath("$.items[1].sourceType").value("GOODS_RECEIPT"))
                .andExpect(jsonPath("$.items[1].sourceId").value(receipt));

        // Every receipt line has exactly one ledger row with the same product, warehouse, quantity and cost.
        Integer untraceable = asContext(buyer.userId(), tenantA, () -> jdbc.queryForObject("""
                select count(*) from procurement.goods_receipt_lines r
                join procurement.goods_receipts g on g.id = r.receipt_id
                join procurement.purchase_order_lines l on l.id = r.order_line_id
                left join inventory.stock_movements m on m.source_line_id = r.id and m.source_id = g.id
                     and m.source_number = g.number and m.product_id = l.product_id and m.warehouse_id = g.warehouse_id
                     and m.quantity = r.quantity and m.unit_cost = r.unit_cost
                where m.id is null""", Integer.class));
        assertThat(untraceable).isZero();
        receiveOrder(id, "r3", take(l1, "1")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("invalid_order_status"));
    }

    @Test
    void overReceiptFollowsTheToleranceFixedAtApproval() throws Exception {
        String strict = approved(line(widget, "10", "1", "0"));
        settings(false, "15", 0);
        receiveOrder(strict, "s1", take(lineId(strict, 0), "11")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("over_receipt"));
        assertThat(onHand(widget, w1)).isEqualTo("none");

        String tolerant = approved(line(widget, "10", "1", "0"));   // 11.5 rounds down to 11 whole pieces
        order(tolerant).andExpect(jsonPath("$.lines[0].receivableQuantity").value("11"));
        receiveOrder(tolerant, "t1", take(lineId(tolerant, 0), "12")).andExpect(status().isConflict());
        receiveOrder(tolerant, "t2", take(lineId(tolerant, 0), "11")).andExpect(status().isCreated());
        order(tolerant).andExpect(jsonPath("$.status").value("RECEIVED"));
    }

    @Test
    void aRefusedLineRollsBackTheWholeReceipt() throws Exception {
        String id = approved(line(widget, "10", "1", "0"), line(flour, "1", "1", "0"));
        receiveOrder(id, "k", take(lineId(id, 0), "5"), take(lineId(id, 1), "9")).andExpect(status().isConflict());
        receiveOrder(id, "k", take(lineId(id, 0), "5"), take(lineId(id, 0), "5")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unknown_order_line"));
        assertThat(onHand(widget, w1)).isEqualTo("none");
        order(id).andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.receipts.length()").value(0));
        receiveOrder(id, "k", take(lineId(id, 0), "5")).andExpect(status().isCreated());
        assertThat(this.<String>read(id, "$.receipts[0].number")).endsWith("-00001");
    }

    @Test
    void draftsAndEndedOrdersCannotReceive() throws Exception {
        String draft = draft(line(widget, "1", "1", "0"));
        receiveOrder(draft, "a", take(lineId(draft, 0), "1")).andExpect(status().isConflict());
        end("close", draft).andExpect(status().isConflict());
        end("cancel", draft).andExpect(status().isOk()).andExpect(jsonPath("$.endReason").value("No longer needed"));
        approve(manager, draft).andExpect(status().isConflict());

        String shortDelivery = approved(line(widget, "10", "1", "0"));
        receiveOrder(shortDelivery, "b", take(lineId(shortDelivery, 0), "9")).andExpect(status().isCreated());
        end("close", shortDelivery).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLOSED"));
        receiveOrder(shortDelivery, "c", take(lineId(shortDelivery, 0), "1")).andExpect(status().isConflict());
    }

    @Test
    void retriesReturnTheOriginalAndAReusedKeyIsAConflict() throws Exception {
        String key = key();
        String id = idOf(call(post(orders(company1)), buyer, tenantA, orderJson(key, line(widget, "5", "1", "0"))));
        call(post(orders(company1)), buyer, tenantA, orderJson(key, line(widget, "5.0", "1.00", "0")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        call(post(orders(company1)), buyer, tenantA, orderJson(key, line(widget, "6", "1", "0")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("idempotency_conflict"));

        approve(manager, id).andExpect(status().isOk());
        String lineId = lineId(id, 0);
        receiveOrder(id, "same", take(lineId, "5")).andExpect(status().isCreated());
        receiveOrder(id, "same", take(lineId, "5")).andExpect(status().isOk());   // even though the order is now RECEIVED
        receiveOrder(id, "same", take(lineId, "4")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("idempotency_conflict"));
        assertThat(onHand(widget, w1)).isEqualTo("5");
    }

    @Test
    void everyActionChecksItsOwnPermission() throws Exception {
        Actor reader = member(tenantA, "procurement.order.read");
        Actor stranger = member(tenantA, "organization.company.read");
        String id = draft(line(widget, "1", "1", "0"));
        String path = orders(company1) + "/" + id;
        String version = "{\"version\":0}";
        String reason = "{\"version\":0,\"reason\":\"x\"}";
        call(get(path), reader, tenantA, null).andExpect(status().isOk());
        call(get(path), stranger, tenantA, null).andExpect(status().isForbidden());
        call(get(orders(company1)), stranger, tenantA, null).andExpect(status().isForbidden());
        call(post(orders(company1)), reader, tenantA, orderJson(key(), line(widget, "1", "1", "0"))).andExpect(status().isForbidden());
        call(put(path), reader, tenantA, orderJson("\"version\":0", line(widget, "1", "1", "0"))).andExpect(status().isForbidden());
        call(post(path + "/approve"), buyer, tenantA, version).andExpect(status().isForbidden());
        call(post(path + "/cancel"), reader, tenantA, reason).andExpect(status().isForbidden());
        call(post(path + "/close"), reader, tenantA, reason).andExpect(status().isForbidden());
        call(post(path + "/receipts"), manager, tenantA, receiptJson("p", take(UUID.randomUUID().toString(), "1")))
                .andExpect(status().isForbidden());
        call(put("/api/v1/companies/" + company1 + "/purchasing/settings"), buyer, tenantA,
                "{\"allowSelfApproval\":true,\"overReceiptPercent\":\"0\",\"version\":0}").andExpect(status().isForbidden());
    }

    @Test
    void ordersAreInvisibleToOtherTenantsAndOtherCompanies() throws Exception {
        String id = approved(line(widget, "1", "1", "0"));
        String lineId = lineId(id, 0);
        String[] all = {"procurement.order.read", "procurement.order.manage", "procurement.order.approve", "procurement.receipt.post"};
        Actor intruder = member(tenantB, all);
        for (String company : new String[] {company1, companyB}) {
            String path = orders(company) + "/" + id;
            call(get(path), intruder, tenantB, null).andExpect(status().isNotFound());
            call(post(path + "/cancel"), intruder, tenantB, "{\"version\":1,\"reason\":\"x\"}").andExpect(status().isNotFound());
            call(post(path + "/receipts"), intruder, tenantB, receiptJson("x", take(lineId, "1"))).andExpect(status().isNotFound());
        }
        call(get(orders(company2) + "/" + id), buyer, tenantA, null).andExpect(status().isNotFound());
        // Another company's order cannot use this company's supplier or warehouse.
        call(post(orders(company2)), buyer, tenantA, orderJson(key(), line(widget, "1", "1", "0")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unknown_supplier"));
        // Nor receive into another company's warehouse.
        call(post(orders(company1) + "/" + id + "/receipts"), buyer, tenantA,
                receiptJson("y", take(lineId, "1")).replace(w1, wOther))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unknown_warehouse"));
    }

    @Test
    void listSearchesAndFilters() throws Exception {
        approved(line(widget, "2", "10", "0"));
        draft(line(widget, "1", "1", "0"));
        call(get(orders(company1)), buyer, tenantA, null).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].total").value("20.00"));
        call(get(orders(company1) + "?status=APPROVED"), buyer, tenantA, null).andExpect(jsonPath("$.items.length()").value(1));
        call(get(orders(company1) + "?q=acme"), buyer, tenantA, null).andExpect(jsonPath("$.items.length()").value(2));
        call(get(orders(company1) + "?q=%25"), buyer, tenantA, null).andExpect(jsonPath("$.items.length()").value(0));
        call(get(orders(company1) + "?size=1"), buyer, tenantA, null).andExpect(jsonPath("$.hasMore").value(true));
        call(get(orders(company1) + "?status=NOPE"), buyer, tenantA, null).andExpect(status().isBadRequest());
    }
}
