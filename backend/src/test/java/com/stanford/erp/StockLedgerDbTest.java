package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** The database guarantees on their own, with no application code in the way. */
class StockLedgerDbTest extends AbstractPostgresTest {

    @Autowired JdbcTemplate jdbc;

    UUID tenant;
    UUID user;
    UUID company;
    UUID warehouse;
    UUID otherWarehouse;   // belongs to a different company
    UUID product;

    private static final String INSERT = "insert into inventory.stock_movements (tenant_id, company_id, product_id, "
            + "warehouse_id, movement_type, quantity, created_by, transfer_id) values (?, ?, ?, ?, ?, ?, ?, ?)";

    @BeforeEach
    void fixtures() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 8);
        tenant = jdbc.queryForObject("insert into platform.tenants (slug, name) values (?, ?) returning id", UUID.class, slug, slug);
        user = jdbc.queryForObject("insert into identity.users (email, display_name) values (?, 'U') returning id",
                UUID.class, "u-" + UUID.randomUUID() + "@example.com");
        asContext(user, tenant, () -> {
            company = company("A");
            UUID second = company("B");
            warehouse = warehouse(company, "W1");
            otherWarehouse = warehouse(second, "W9");
            UUID unit = jdbc.queryForObject("insert into inventory.units_of_measure (tenant_id, code, name, decimal_places, "
                    + "created_by, updated_by) values (?, 'PCS', 'Piece', 0, ?, ?) returning id", UUID.class, tenant, user, user);
            product = jdbc.queryForObject("insert into inventory.products (tenant_id, company_id, sku, name, base_uom_id, "
                            + "created_by, updated_by) values (?, ?, 'P1', 'Widget', ?, ?, ?) returning id",
                    UUID.class, tenant, company, unit, user, user);
            return null;
        });
    }

    private UUID company(String code) {
        return jdbc.queryForObject("insert into organization.companies (tenant_id, code, name, base_currency, country_code, "
                + "created_by, updated_by) values (?, ?, ?, 'KES', 'KE', ?, ?) returning id", UUID.class, tenant, code, code, user, user);
    }

    private UUID warehouse(UUID companyId, String code) {
        return jdbc.queryForObject("insert into organization.warehouses (tenant_id, company_id, code, name, created_by, updated_by) "
                + "values (?, ?, ?, ?, ?, ?) returning id", UUID.class, tenant, companyId, code, code, user, user);
    }

    private void insert(String type, String quantity, UUID warehouseId, UUID transferId) {
        asContext(user, tenant, () -> jdbc.update(INSERT, tenant, company, product, warehouseId, type,
                new java.math.BigDecimal(quantity), user, transferId));
    }

    @Test
    void theApplicationRoleCannotRewriteHistory() {
        insert("TRANSFER_IN", "5", warehouse, UUID.randomUUID());   // the one kind that needs no value
        assertThatThrownBy(() -> asContext(user, tenant, () -> jdbc.update("update inventory.stock_movements set quantity = 99")))
                .satisfies(error -> assertPostgresCauseContains(error, "permission denied"));
        assertThatThrownBy(() -> asContext(user, tenant, () -> jdbc.update("delete from inventory.stock_movements")))
                .satisfies(error -> assertPostgresCauseContains(error, "permission denied"));
    }

    @Test
    void evenTheDatabaseOwnerCannotRewriteHistory() {
        insert("TRANSFER_IN", "5", warehouse, UUID.randomUUID());   // the one kind that needs no value
        assertThatThrownBy(() -> adminJdbc().update("update inventory.stock_movements set note = 'tampered'"))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> adminJdbc().update("delete from inventory.stock_movements"))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> adminJdbc().execute("truncate inventory.stock_movements cascade"))
                .hasMessageContaining("append-only");
    }

    @Test
    void constraintsRejectMeaninglessMovements() {
        assertThatThrownBy(() -> insert("RECEIPT", "-1", warehouse, null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("ISSUE", "1", warehouse, null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("ADJUSTMENT", "0", warehouse, null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("TRANSFER_IN", "1", warehouse, null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("RECEIPT", "1", warehouse, UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aMovementCannotUseAWarehouseFromAnotherCompany() {
        assertThatThrownBy(() -> insert("RECEIPT", "1", otherWarehouse, null)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theSnapshotCanNeverBeNegative() {
        asContext(user, tenant, () -> jdbc.update("insert into inventory.stock_balances (tenant_id, company_id, product_id, "
                + "warehouse_id, on_hand) values (?, ?, ?, ?, 5)", tenant, company, product, warehouse));
        assertThatThrownBy(() -> asContext(user, tenant, () -> jdbc.update(
                "update inventory.stock_balances set on_hand = on_hand - 6")))
                .hasMessageContaining("stock_balances_non_negative");
    }
}
