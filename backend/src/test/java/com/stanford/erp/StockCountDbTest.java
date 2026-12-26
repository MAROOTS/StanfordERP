package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** The guards on their own: direct SQL, with no service code in the way. Fixtures are made through the API. */
@AutoConfigureMockMvc
class StockCountDbTest extends StockCountTestSupport {

    private void refused(String message, String statement, Object... args) {
        assertThatThrownBy(() -> asContext(counter.userId(), tenantA, () -> jdbc.update(statement, args)))
                .satisfies(e -> assertPostgresCauseContains(e, message));
    }

    private static final String APPROVE = "update inventory.stock_counts set status = 'POSTED', approved_by = ?, approved_at = now() where id = ?";

    @Test
    void aSubmittedCountIsFrozenAndCannotSkipSteps() throws Exception {
        UUID id = UUID.fromString(start(w1));
        refused("cannot go from", "update inventory.stock_counts set status = 'POSTED', submitted_by = ?, submitted_at = now(), "
                + "approved_by = ?, approved_at = now() where id = ?", counter.userId(), approver.userId(), id);
        refused("cannot change", "update inventory.stock_counts set warehouse_id = ?::uuid where id = ?", w2, id);
        refused("count_complete", "update inventory.stock_count_lines set counted = 3 where count_id = ?", id);
        refused("another one", "update inventory.stock_count_lines set product_id = ?::uuid where count_id = ?", tracked, id);
        counted(id.toString(), widget, "8");
        submitted(id.toString());
        refused("frozen", "update inventory.stock_count_lines set note = 'x' where count_id = ?", id);
        refused("frozen", "insert into inventory.stock_count_lines (tenant_id, company_id, count_id, product_id) values (?, ?::uuid, ?, ?::uuid)",
                tenantA, company1, id, tracked);
        refused("permission denied", "delete from inventory.stock_count_lines where count_id = ?", id);
        refused("permission denied", "delete from inventory.stock_counts where id = ?", id);
        assertThatThrownBy(() -> adminJdbc().update("delete from inventory.stock_count_lines")).hasMessageContaining("does not allow");
    }

    @Test
    void theDatabaseItselfSeparatesDutiesAndInsistsOnTheCorrections() throws Exception {
        UUID id = UUID.fromString(start(w1));
        Actor second = member(tenantA, "inventory.count.read", "inventory.count.record");
        tally(second, id.toString(), widget, "8").andExpect(status().isOk());
        submitted(id.toString());
        refused("separation_of_duties", APPROVE, counter.userId(), id);
        refused("whoever counted cannot approve", APPROVE, second.userId(), id);
        refused("must correct every difference", APPROVE, approver.userId(), id);
        refused("does not match its stock count", """
                insert into inventory.stock_movements (tenant_id, company_id, product_id, warehouse_id, movement_type, quantity,
                    created_by, source_type, source_id, source_line_id, source_number)
                select l.tenant_id, l.company_id, l.product_id, c.warehouse_id, 'ADJUSTMENT', -2, l.counted_by, 'STOCK_COUNT', c.id, l.id, c.number
                  from inventory.stock_count_lines l join inventory.stock_counts c on c.id = l.count_id
                 where c.id = ? and l.counted is not null""", id);   // right in every way, but nobody approved it
        assertThat(onHand(widget, w1)).isEqualTo("10");
        approve(id.toString()).andExpect(status().isOk());
        refused("cannot go from", "update inventory.stock_counts set status = 'COUNTING' where id = ?", id);
        refused("cannot go from", "update inventory.stock_counts set sent_back_reason = 'x' where id = ?", id);
    }

    @Test
    void anotherTenantSeesNothing() throws Exception {
        counted(start(w1), widget, "8");
        call(put("/api/v1/companies/" + company1 + "/inventory/settings"),
                approver, tenantA, "{\"allowSelfCountApproval\":true,\"version\":0}").andExpect(status().isOk());
        for (String table : new String[] {"settings", "stock_counts", "stock_count_lines"}) {
            String count = "select count(*) from inventory." + table;
            assertThat(asContext(adminB.userId(), tenantB, () -> jdbc.queryForObject(count, Integer.class))).as(table).isZero();
            assertThat(asContext(counter.userId(), tenantA, () -> jdbc.queryForObject(count, Integer.class))).as(table).isPositive();
        }
    }
}
