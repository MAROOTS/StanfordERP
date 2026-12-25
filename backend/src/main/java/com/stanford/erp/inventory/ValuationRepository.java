package com.stanford.erp.inventory;

import com.stanford.erp.inventory.ValuationDtos.ValueDiscrepancy;
import com.stanford.erp.inventory.ValuationDtos.ValueEntryView;
import com.stanford.erp.inventory.ValuationDtos.ValueView;
import com.stanford.erp.platform.document.Decimals;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The value ledger and its running totals. Every query filters by tenant explicitly; RLS enforces it regardless. */
@Repository
public class ValuationRepository {

    private final JdbcTemplate jdbc;

    public ValuationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------- costing ----------------

    /** Locks the product's totals until commit, creating them the first time. */
    StockCost lock(UUID tenantId, UUID companyId, UUID productId) {
        jdbc.update("insert into inventory.stock_values (tenant_id, company_id, product_id) values (?, ?, ?) on conflict do nothing",
                tenantId, companyId, productId);
        return jdbc.queryForObject("""
                select quantity, value, unit_cost from inventory.stock_values
                where tenant_id = ? and company_id = ? and product_id = ? for update
                """, (rs, i) -> new StockCost(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3)),
                tenantId, companyId, productId);
    }

    /** Adds the entry that leads from before to after. The caller holds the lock. */
    void addEntry(UUID tenantId, UUID companyId, UUID productId, String kind, UUID movementId, StockCost before,
                  StockCost after, String note, UUID userId) {
        jdbc.update("""
                insert into inventory.stock_value_entries
                  (tenant_id, company_id, product_id, entry_no, kind, movement_id, quantity, value, quantity_after,
                   value_after, note, created_by)
                select tenant_id, company_id, product_id, last_entry_no + 1, ?, ?, ?, ?, ?, ?, ?, ?
                from inventory.stock_values where tenant_id = ? and company_id = ? and product_id = ?
                """, kind, movementId, after.quantity().subtract(before.quantity()), after.value().subtract(before.value()),
                after.quantity(), after.value(), note, userId, tenantId, companyId, productId);
        jdbc.update("""
                update inventory.stock_values
                   set quantity = ?, value = ?, unit_cost = ?, last_entry_no = last_entry_no + 1, updated_at = now()
                 where tenant_id = ? and company_id = ? and product_id = ?
                """, after.quantity(), after.value(), after.unitCost(), tenantId, companyId, productId);
    }

    /** For a cost that is now known but changes no value: stock declared to be worth nothing. */
    void setUnitCost(UUID tenantId, UUID companyId, UUID productId, BigDecimal unitCost) {
        jdbc.update("update inventory.stock_values set unit_cost = ?, updated_at = now() where tenant_id = ? and company_id = ? and product_id = ?",
                unitCost, tenantId, companyId, productId);
    }

    // ---------------- reads ----------------

    List<ValueView> list(UUID tenantId, UUID companyId, String currency, String q, int limit, long offset) {
        StringBuilder sql = new StringBuilder(VALUE_SELECT).append(" and v.quantity > 0");
        List<Object> args = new ArrayList<>(List.of(tenantId, companyId));
        if (q != null && !q.isBlank()) {
            String like = "%" + StockRepository.escapeLike(q.trim()) + "%";
            sql.append(" and (p.sku ilike ? escape '\\' or p.name ilike ? escape '\\')");
            args.addAll(List.of(like, like));
        }
        sql.append(" order by p.sku limit ? offset ?");
        args.addAll(List.of(limit, offset));
        return jdbc.query(sql.toString(), (rs, i) -> value(rs, currency), args.toArray());
    }

    ValueView find(UUID tenantId, UUID companyId, UUID productId, String currency) {
        return jdbc.queryForObject(VALUE_SELECT + " and v.product_id = ?", (rs, i) -> value(rs, currency),
                tenantId, companyId, productId);
    }

    private static final String VALUE_SELECT = """
            select v.product_id, p.sku, p.name, u.code as uom_code, u.decimal_places, v.quantity, v.unit_cost, v.value
            from inventory.stock_values v
            join inventory.products p on p.id = v.product_id and p.tenant_id = v.tenant_id
            join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
            where v.tenant_id = ? and v.company_id = ?
            """;

    private static ValueView value(ResultSet rs, String currency) throws SQLException {
        BigDecimal cost = rs.getBigDecimal("unit_cost");
        return new ValueView(rs.getObject("product_id", UUID.class), rs.getString("sku"), rs.getString("name"),
                rs.getString("uom_code"), Decimals.atLeast(rs.getBigDecimal("quantity"), rs.getInt("decimal_places")),
                cost == null ? null : Decimals.money(cost.setScale(6, RoundingMode.HALF_UP), currency),
                Decimals.money(rs.getBigDecimal("value"), currency));
    }

    BigDecimal total(UUID tenantId, UUID companyId) {
        return jdbc.queryForObject("select coalesce(sum(value), 0) from inventory.stock_values where tenant_id = ? and company_id = ?",
                BigDecimal.class, tenantId, companyId);
    }

    /** Newest first. */
    List<ValueEntryView> entries(UUID tenantId, UUID companyId, UUID productId, String currency, int limit, long offset) {
        return jdbc.query("""
                select e.entry_no, e.kind, m.movement_type, w.code as warehouse_code, m.source_number,
                       coalesce(e.note, m.note) as note, e.quantity, e.value, e.quantity_after, e.value_after,
                       m.occurred_at, e.created_at, usr.display_name, u.decimal_places
                from inventory.stock_value_entries e
                join inventory.products p on p.id = e.product_id and p.tenant_id = e.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                left join inventory.stock_movements m on m.id = e.movement_id and m.tenant_id = e.tenant_id
                left join organization.warehouses w on w.id = m.warehouse_id and w.tenant_id = m.tenant_id
                left join identity.users usr on usr.id = e.created_by
                where e.tenant_id = ? and e.company_id = ? and e.product_id = ?
                order by e.entry_no desc limit ? offset ?
                """, (rs, i) -> {
                    int d = rs.getInt("decimal_places");
                    return new ValueEntryView(rs.getLong("entry_no"), rs.getString("kind"), rs.getString("movement_type"),
                            rs.getString("warehouse_code"), rs.getString("source_number"), rs.getString("note"),
                            Decimals.atLeast(rs.getBigDecimal("quantity"), d), Decimals.money(rs.getBigDecimal("value"), currency),
                            Decimals.atLeast(rs.getBigDecimal("quantity_after"), d),
                            Decimals.money(rs.getBigDecimal("value_after"), currency), instant(rs, "occurred_at"),
                            instant(rs, "created_at"), rs.getString("display_name"));
                }, tenantId, companyId, productId, limit, offset);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** Adds everything up again from the entries, and compares it with the totals and with the warehouses. */
    List<ValueDiscrepancy> reconcile(UUID tenantId, UUID companyId, String currency) {
        return jdbc.query("""
                select p.id, p.sku, coalesce(b.on_hand, 0) as on_hand, coalesce(v.quantity, 0) as valued,
                       coalesce(e.quantity, 0) as entry_quantity, coalesce(v.value, 0) as value, coalesce(e.value, 0) as entry_value
                from inventory.products p
                left join inventory.stock_values v
                       on v.tenant_id = p.tenant_id and v.company_id = p.company_id and v.product_id = p.id
                left join (select product_id, sum(on_hand) as on_hand from inventory.stock_balances
                            where tenant_id = ? and company_id = ? group by product_id) b on b.product_id = p.id
                left join (select product_id, sum(quantity) as quantity, sum(value) as value from inventory.stock_value_entries
                            where tenant_id = ? and company_id = ? group by product_id) e on e.product_id = p.id
                where p.tenant_id = ? and p.company_id = ?
                  and (coalesce(b.on_hand, 0) <> coalesce(v.quantity, 0) or coalesce(e.quantity, 0) <> coalesce(v.quantity, 0)
                       or coalesce(e.value, 0) <> coalesce(v.value, 0))
                order by p.sku
                """, (rs, i) -> new ValueDiscrepancy(rs.getObject("id", UUID.class), rs.getString("sku"),
                Decimals.plain(rs.getBigDecimal("on_hand")), Decimals.plain(rs.getBigDecimal("valued")),
                Decimals.plain(rs.getBigDecimal("entry_quantity")), Decimals.money(rs.getBigDecimal("value"), currency),
                Decimals.money(rs.getBigDecimal("entry_value"), currency)),
                tenantId, companyId, tenantId, companyId, tenantId, companyId);
    }
}
