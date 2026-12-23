package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** The guards on their own: direct SQL, with no service code in the way. Fixtures are made through the API. */
@AutoConfigureMockMvc
class PurchasingDbTest extends PurchasingTestSupport {

    private int sql(String statement, Object... args) {
        return asContext(buyer.userId(), tenantA, () -> jdbc.update(statement, args));
    }

    private void refused(String message, String statement, Object... args) {
        assertThatThrownBy(() -> sql(statement, args)).satisfies(e -> assertPostgresCauseContains(e, message));
    }

    @Test
    void anApprovedOrderIsFrozen() throws Exception {
        UUID id = UUID.fromString(approved(line(widget, "10", "5", "0")));
        refused("frozen", "update procurement.purchase_orders set exchange_rate = 2 where id = ?", id);
        refused("frozen", "update procurement.purchase_orders set note = 'x' where id = ?", id);
        refused("cannot be rewritten", "update procurement.purchase_orders set approved_by = ? where id = ?", admin.userId(), id);
        refused("cannot go from", "update procurement.purchase_orders set status = 'DRAFT' where id = ?", id);
        refused("cannot be rewritten", "update procurement.purchase_orders set status = 'DRAFT', approved_by = null, "
                + "approved_at = null where id = ?", id);
        refused("number cannot change", "update procurement.purchase_orders set number = 'PO-1' where id = ?", id);
        refused("frozen", "update procurement.purchase_order_lines set unit_price = 1 where order_id = ?", id);
        refused("frozen", "update procurement.purchase_order_lines set max_receivable = 999 where order_id = ?", id);
        refused("frozen", "delete from procurement.purchase_order_lines where order_id = ?", id);
        refused("purchase_order_lines_not_over_received",
                "update procurement.purchase_order_lines set received_quantity = 11 where order_id = ?", id);
        refused("permission denied", "delete from procurement.purchase_orders where id = ?", id);
    }

    @Test
    void theDatabaseItselfSeparatesDuties() throws Exception {
        UUID id = UUID.fromString(draft(line(widget, "10", "5", "0")));
        String approve = "update procurement.purchase_orders set status = 'APPROVED', approved_at = now(), approved_by = ? where id = ?";
        refused("purchase_orders_separation_of_duties", approve, buyer.userId(), id);
        refused("purchase_orders_approval_matches_status", "update procurement.purchase_orders set status = 'APPROVED' where id = ?", id);
        refused("purchase_order_lines_not_over_received",
                "update procurement.purchase_order_lines set received_quantity = 1 where order_id = ?", id);
        assertThat(sql(approve, manager.userId(), id)).isEqualTo(1);
    }

    @Test
    void receiptsAreAppendOnlyEvenForTheOwner() throws Exception {
        String id = approved(line(widget, "10", "5", "0"));
        receiveOrder(id, "k", take(lineId(id, 0), "4"));
        refused("permission denied", "update procurement.goods_receipts set note = 'x'");
        refused("permission denied", "delete from procurement.goods_receipt_lines");
        // Totals cannot be moved by hand, in either direction: they must match the documents at commit.
        for (String quantity : new String[] {"0", "3", "5"}) {
            refused("do not match", "update procurement.purchase_order_lines set received_quantity = ?::numeric where order_id = ?::uuid",
                    quantity, id);
        }
        refused("do not match", "update procurement.goods_receipt_lines set returned_quantity = 1");
        refused("goods_receipt_lines_not_over_returned", "update procurement.goods_receipt_lines set returned_quantity = 5");
        takeBack(id, 0, "RETURN", "back", "1", "").andExpect(status().isCreated());
        refused("does not allow", "update procurement.goods_receipt_lines set returned_quantity = 0");
        refused("permission denied", "update procurement.goods_receipt_lines set quantity = 9");
        refused("permission denied", "update procurement.goods_returns set reason = 'x'");
        refused("permission denied", "delete from procurement.goods_return_lines");
        for (String attack : new String[] {"update procurement.goods_receipts set note = 'x'",
                "update procurement.goods_receipt_lines set unit_cost = 0",
                "delete from procurement.goods_receipt_lines", "truncate procurement.goods_receipts cascade",
                "update procurement.goods_returns set reason = 'x'", "delete from procurement.goods_return_lines"}) {
            assertThatThrownBy(() -> adminJdbc().execute(attack)).hasMessageContaining("does not allow");
        }
    }

    @Test
    void aReceiptLineCannotPointAtAnotherOrder() throws Exception {
        String first = approved(line(widget, "10", "5", "0"));
        String second = approved(line(widget, "10", "5", "0"));
        receiveOrder(first, "k", take(lineId(first, 0), "1"));
        String receipt = read(first, "$.receipts[0].id");
        String foreignLine = lineId(second, 0);
        for (String order : new String[] {first, second}) {
            refused("violates foreign key", "insert into procurement.goods_receipt_lines (tenant_id, company_id, order_id, "
                    + "receipt_id, order_line_id, quantity, unit_cost) values (?, ?::uuid, ?::uuid, ?::uuid, ?::uuid, 1, 1)",
                    tenantA, company1, order, receipt, foreignLine);
        }
    }

    @Test
    void oneReceiptLineCannotReachTheLedgerTwice() throws Exception {
        String id = approved(line(widget, "10", "5", "0"));
        receiveOrder(id, "k", take(lineId(id, 0), "4"));
        refused("stock_movements_source_line_uq", """
                insert into inventory.stock_movements (tenant_id, company_id, product_id, warehouse_id, movement_type,
                    quantity, created_by, source_type, source_id, source_line_id, source_number)
                select tenant_id, company_id, product_id, warehouse_id, movement_type, quantity, created_by, source_type,
                    source_id, source_line_id, source_number from inventory.stock_movements where source_id is not null""");
    }

    @Test
    void anotherTenantSeesNothing() throws Exception {
        String id = approved(line(widget, "10", "5", "0"));
        receiveOrder(id, "k", take(lineId(id, 0), "4"));
        takeBack(id, 0, "CORRECTION", "back", "1", "").andExpect(status().isCreated());
        settings(false, "5", 0);
        for (String table : new String[] {"procurement.settings", "platform.document_numbers", "procurement.purchase_orders",
                "procurement.purchase_order_lines", "procurement.goods_receipts", "procurement.goods_receipt_lines",
                "procurement.goods_returns", "procurement.goods_return_lines"}) {
            String count = "select count(*) from " + table;
            assertThat(asContext(adminB.userId(), tenantB, () -> jdbc.queryForObject(count, Integer.class))).as(table).isZero();
            assertThat(asContext(buyer.userId(), tenantA, () -> jdbc.queryForObject(count, Integer.class))).as(table).isPositive();
        }
    }
}
