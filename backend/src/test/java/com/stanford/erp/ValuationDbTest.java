package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** The guards on their own: direct SQL, with no service code in the way. */
@AutoConfigureMockMvc
class ValuationDbTest extends SalesTestSupport {

    private static final String ENTRY = "insert into inventory.stock_value_entries (tenant_id, company_id, product_id, entry_no, kind, "
            + "movement_id, quantity, value, quantity_after, value_after, note, created_by) select tenant_id, company_id, product_id, ";

    private void refused(String message, String statement, Object... args) {
        assertThatThrownBy(() -> asContext(admin.userId(), tenantA, () -> jdbc.update(statement, args)))
                .satisfies(e -> assertPostgresCauseContains(e, message));
    }

    @Test
    void noStockMovesWithoutAValue() throws Exception {
        receive(widget, w1, "10");
        refused("a stock movement needs a value", "insert into inventory.stock_movements (tenant_id, company_id, product_id, "
                + "warehouse_id, movement_type, quantity, created_by) select tenant_id, company_id, product_id, warehouse_id, "
                + "'RECEIPT', 5, created_by from inventory.stock_movements");
    }

    @Test
    void valuesCannotDriftFromTheirEntries() throws Exception {
        receive(widget, w1, "10");
        refused("does not match its entries", "update inventory.stock_values set value = 999");
        refused("does not match its entries", "update inventory.stock_values set quantity = 9");
        refused("nothing_is_worth_nothing", "update inventory.stock_values set quantity = 0");
        String from = " from inventory.stock_value_entries";
        refused("does not match its entries", ENTRY + "2, 'REVALUATION', null, 0, 5, 10, 105, 'x', created_by" + from);
        refused("must continue from the one before", ENTRY + "2, 'REVALUATION', null, 0, 5, 10, 999, 'x', created_by" + from);
        refused("must continue from the one before", ENTRY + "3, 'REVALUATION', null, 0, 5, 10, 105, 'x', created_by" + from);
        refused("must match its movement", ENTRY + "2, 'MOVEMENT', movement_id, 1, 5, 11, 105, null, created_by" + from);
        refused("only made when valuation begins", ENTRY + "1, 'OPENING', null, 1, 1, 1, 1, null, null" + from);
    }

    @Test
    void theValueLedgerIsAppendOnly() throws Exception {
        receive(widget, w1, "10");
        refused("permission denied", "update inventory.stock_value_entries set value = 1");
        refused("permission denied", "delete from inventory.stock_value_entries");
        refused("permission denied", "delete from inventory.stock_values");
        for (String attack : new String[] {"update inventory.stock_value_entries set value = 1",
                "delete from inventory.stock_value_entries", "truncate inventory.stock_value_entries"}) {
            assertThatThrownBy(() -> adminJdbc().execute(attack)).hasMessageContaining("append-only");
        }
    }

    @Test
    void shipmentsAreCostedAndAnotherTenantSeesNothing() throws Exception {
        receive(widget, w1, "10");
        String order = confirmed(line(widget, "6", null, "0"));
        ship(order, "k", take(read(order, "$.lines[0].id"), "4"));
        assertThat(asContext(admin.userId(), tenantA, () -> jdbc.queryForObject("""
                select e.value from inventory.stock_value_entries e join inventory.stock_movements m on m.id = e.movement_id
                where m.source_type = 'SHIPMENT'""", BigDecimal.class))).isEqualByComparingTo("-40");
        expectValue(widget, "6", "10.00", "60.00");
        for (String table : new String[] {"inventory.stock_values", "inventory.stock_value_entries"}) {
            String count = "select count(*) from " + table;
            assertThat(asContext(adminB.userId(), tenantB, () -> jdbc.queryForObject(count, Integer.class))).as(table).isZero();
        }
    }
}
