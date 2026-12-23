package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** The guards on their own: direct SQL, with no service code in the way. Fixtures are made through the API. */
@AutoConfigureMockMvc
class SalesDbTest extends SalesTestSupport {

    private void refused(String message, String statement, Object... args) {
        assertThatThrownBy(() -> asContext(seller.userId(), tenantA, () -> jdbc.update(statement, args)))
                .satisfies(e -> assertPostgresCauseContains(e, message));
    }

    @Test
    void reservedTotalsCannotDriftFromTheReservations() throws Exception {
        receive(widget, w1, "10");
        confirmed(line(widget, "6", null, "0"));
        refused("does not match the reservations", "update inventory.stock_balances set reserved = 5");
        refused("does not match the reservations", "update inventory.stock_reservations set quantity = 1");
        refused("does not match the reservations", "delete from inventory.stock_reservations");
        refused("stock_balances_reserved_covered", "update inventory.stock_balances set reserved = 11");
        refused("stock_balances_reserved_covered", "update inventory.stock_balances set on_hand = 5");
    }

    @Test
    void aConfirmedOrderIsFrozenAndShipmentsAreAppendOnly() throws Exception {
        receive(widget, w1, "10");
        String order = confirmed(line(widget, "6", null, "0"));
        UUID id = UUID.fromString(order);
        ship(order, "k", take(read(order, "$.lines[0].id"), "2")).andExpect(status().isCreated());
        refused("frozen", "update sales.sales_orders set exchange_rate = 2 where id = ?", id);
        refused("cannot be rewritten", "update sales.sales_orders set confirmed_by = ? where id = ?", admin.userId(), id);
        refused("cannot go from", "update sales.sales_orders set status = 'CANCELLED' where id = ?", id);
        refused("frozen", "update sales.sales_order_lines set unit_price = 1 where order_id = ?", id);
        refused("frozen", "update sales.sales_order_lines set shipped_quantity = 1 where order_id = ?", id);
        refused("do not match the shipments", "update sales.sales_order_lines set shipped_quantity = 3 where order_id = ?", id);
        refused("sales_order_lines_not_over_shipped", "update sales.sales_order_lines set shipped_quantity = 7 where order_id = ?", id);
        refused("permission denied", "delete from sales.sales_orders where id = ?", id);
        refused("permission denied", "update sales.shipments set note = 'x'");
        for (String attack : new String[] {"update sales.shipments set note = 'x'", "delete from sales.shipment_lines",
                "truncate sales.shipments cascade", "delete from sales.sales_orders"}) {
            assertThatThrownBy(() -> adminJdbc().execute(attack)).hasMessageContaining("does not allow");
        }
    }

    @Test
    void aCustomerCannotHaveAPriceListInAnotherCurrency() throws Exception {
        refused("violates foreign key", "update sales.customers set currency = 'USD' where id = ?::uuid", customer);
    }

    @Test
    void anotherTenantSeesNothing() throws Exception {
        receive(widget, w1, "10");
        String order = confirmed(line(widget, "6", null, "0"));
        ship(order, "k", take(read(order, "$.lines[0].id"), "2")).andExpect(status().isCreated());
        for (String table : new String[] {"inventory.stock_reservations", "sales.customers", "sales.price_lists",
                "sales.price_list_items", "sales.sales_orders", "sales.sales_order_lines", "sales.shipments",
                "sales.shipment_lines"}) {
            String count = "select count(*) from " + table;
            assertThat(asContext(adminB.userId(), tenantB, () -> jdbc.queryForObject(count, Integer.class))).as(table).isZero();
            assertThat(asContext(seller.userId(), tenantA, () -> jdbc.queryForObject(count, Integer.class))).as(table).isPositive();
        }
    }
}
