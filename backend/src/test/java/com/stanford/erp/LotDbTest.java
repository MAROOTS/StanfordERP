package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** The guards on their own: direct SQL, with no service code in the way. Fixtures are made through the API. */
@AutoConfigureMockMvc
class LotDbTest extends StockTestSupport {

    String laptop;

    @BeforeEach
    void setUpLots() throws Exception {
        laptop = createProduct("LAP-1", "Laptop", pcs, "GOODS", "SERIAL");
        receiveLots(tracked, w1, "5", "B1/5/" + day(9));
        receiveLots(laptop, w1, "2", "SN-1", "SN-2");
    }

    private void refused(String message, String statement, Object... args) {
        assertThatThrownBy(() -> asContext(admin.userId(), tenantA, () -> jdbc.update(statement, args)))
                .satisfies(e -> assertPostgresCauseContains(e, message));
    }

    private static final String MOVEMENT = """
            insert into inventory.stock_movements (tenant_id, company_id, product_id, warehouse_id, movement_type, quantity, created_by)
            values (?, ?::uuid, ?::uuid, ?::uuid, 'RECEIPT', 1, ?)""";

    @Test
    void whatMovedAndWhatALotIsCannotChange() {
        refused("permission denied", "update inventory.stock_movement_lots set quantity = 1");
        refused("permission denied", "delete from inventory.stock_movement_lots");
        refused("permission denied", "delete from inventory.lots");
        refused("only the expiry date", "update inventory.lots set code = 'OTHER' where code = 'B1'");
        refused("only_batches_expire", "update inventory.lots set expires_on = current_date where code = 'SN-1'");
        assertThatThrownBy(() -> adminJdbc().update("delete from inventory.stock_movement_lots")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> adminJdbc().update("update inventory.products set tracking = 'NONE' where id = ?::uuid", tracked))
                .isInstanceOf(Exception.class);
    }

    @Test
    void lotsAlwaysAddUp() throws Exception {
        refused("must add up", MOVEMENT, tenantA, company1, tracked, w1, admin.userId());
        receiveLots(tracked, w1, "1", "B2/1");
        refused("must add up", """
                insert into inventory.stock_movement_lots (tenant_id, company_id, product_id, movement_id, lot_id, quantity)
                select x.tenant_id, x.company_id, x.product_id, x.movement_id, b2.id, 1 from inventory.stock_movement_lots x
                  join inventory.lots b1 on b1.id = x.lot_id and b1.code = 'B1'
                  join inventory.lots b2 on b2.product_id = x.product_id and b2.code = 'B2'""");   // a movement from before
        refused("do not match the stock on hand", "update inventory.stock_lot_balances set on_hand = 4 where tracking = 'BATCH'");
        refused("do not match the stock on hand", "delete from inventory.stock_lot_balances where tracking = 'BATCH'");
        refused("do not match the stock on hand", "update inventory.stock_balances set on_hand = on_hand + 1 where product_id = ?::uuid", laptop);
        refused("serial_single", "update inventory.stock_lot_balances set on_hand = 2 where tracking = 'SERIAL'");
    }

    @Test
    void aSerialNumberCannotBeInTwoPlaces() throws Exception {
        receiveLots(laptop, w2, "1", "SN-3");
        refused("serial_once", """
                insert into inventory.stock_lot_balances (tenant_id, company_id, product_id, warehouse_id, lot_id, tracking, on_hand)
                select tenant_id, company_id, product_id, ?::uuid, id, tracking, 1 from inventory.lots where code = 'SN-1'""", w2);
    }

    @Test
    void anotherTenantSeesNothing() {
        for (String table : new String[] {"lots", "stock_movement_lots", "stock_lot_balances"}) {
            String count = "select count(*) from inventory." + table;
            assertThat(asContext(adminB.userId(), tenantB, () -> jdbc.queryForObject(count, Integer.class))).as(table).isZero();
            assertThat(asContext(admin.userId(), tenantA, () -> jdbc.queryForObject(count, Integer.class))).as(table).isEqualTo(3);
        }
        refused("row-level security", """
                insert into inventory.lots (tenant_id, company_id, product_id, tracking, code, created_by, updated_by)
                values (?, ?::uuid, ?::uuid, 'BATCH', 'X', ?, ?)""", tenantB, companyB, UUID.randomUUID(), admin.userId(), admin.userId());
    }
}
