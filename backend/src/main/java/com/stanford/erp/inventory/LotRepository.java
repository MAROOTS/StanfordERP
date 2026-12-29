package com.stanford.erp.inventory;

import com.stanford.erp.inventory.LotDtos.LotChoice;
import com.stanford.erp.inventory.LotDtos.LotQuantity;
import com.stanford.erp.inventory.LotDtos.LotView;
import com.stanford.erp.inventory.StockDtos.Discrepancy;
import com.stanford.erp.platform.document.Decimals;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Batches and serial numbers. Every query filters by tenant explicitly; RLS enforces it regardless. */
@Repository
public class LotRepository {

    /** expired: as of today, where the company is. */
    record Lot(UUID id, String code, LocalDate expiresOn, boolean expired) {}

    /** quantity is always positive. */
    record Moved(UUID lotId, BigDecimal quantity) {}

    private final JdbcTemplate jdbc;

    public LotRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------- lots ----------------

    Map<String, Lot> find(UUID tenantId, UUID companyId, UUID productId, Collection<String> codes) {
        Map<String, Lot> found = new HashMap<>();
        jdbc.query("""
                select id, code, expires_on, coalesce(expires_on < inventory.local_date(company_id, now()), false) as expired
                from inventory.lots where tenant_id = ? and company_id = ? and product_id = ? and code = any(?)
                """, rs -> {
                    found.put(rs.getString("code"), new Lot(rs.getObject("id", UUID.class), rs.getString("code"),
                            rs.getObject("expires_on", LocalDate.class), rs.getBoolean("expired")));
                }, tenantId, companyId, productId, codes.toArray(new String[0]));
        return found;
    }

    /** Someone else may be adding the same lot at this moment: then theirs is kept. */
    void addMissing(UUID tenantId, UUID companyId, UUID productId, String tracking, UUID userId, List<LotService.Entry> lots) {
        jdbc.batchUpdate("""
                insert into inventory.lots (tenant_id, company_id, product_id, tracking, code, expires_on, created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?) on conflict (tenant_id, company_id, product_id, code) do nothing
                """, lots.stream().map(l -> new Object[] {tenantId, companyId, productId, tracking, l.code(), l.expiresOn(), userId, userId})
                .toList());
    }

    /** Locks it. Empty when it does not exist or is another company's. */
    Optional<LotView> lock(UUID tenantId, UUID companyId, UUID lotId) {
        return jdbc.query("""
                select t.id, t.product_id, p.sku, p.name, u.code as uom_code, t.tracking, t.code, t.expires_on, t.version
                from inventory.lots t
                join inventory.products p on p.id = t.product_id and p.tenant_id = t.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                where t.tenant_id = ? and t.company_id = ? and t.id = ? for no key update of t
                """, (rs, i) -> new LotView(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class), rs.getString("sku"),
                rs.getString("name"), rs.getString("uom_code"), rs.getString("tracking"), rs.getString("code"),
                rs.getObject("expires_on", LocalDate.class), false, null, null, null, rs.getLong("version")),
                tenantId, companyId, lotId).stream().findFirst();
    }

    void setExpiry(UUID tenantId, UUID lotId, LocalDate expiresOn, UUID userId) {
        jdbc.update("update inventory.lots set expires_on = ?, updated_by = ?, updated_at = now(), version = version + 1 where tenant_id = ? and id = ?",
                expiresOn, userId, tenantId, lotId);
    }

    // ---------------- movements ----------------

    void addToMovement(UUID tenantId, UUID companyId, UUID productId, UUID movementId, List<Moved> lots, boolean incoming) {
        jdbc.batchUpdate("""
                insert into inventory.stock_movement_lots (tenant_id, company_id, product_id, movement_id, lot_id, quantity)
                values (?, ?, ?, ?, ?, ?)
                """, lots.stream().map(l -> new Object[] {tenantId, companyId, productId, movementId, l.lotId(),
                        incoming ? l.quantity() : l.quantity().negate()}).toList());
    }

    /** The caller holds the balance row of this product and warehouse, here and in take(). */
    void put(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId, String tracking, List<Moved> lots) {
        jdbc.batchUpdate("""
                insert into inventory.stock_lot_balances (tenant_id, company_id, product_id, warehouse_id, lot_id, tracking, on_hand)
                values (?, ?, ?, ?, ?, ?, ?)
                on conflict (tenant_id, company_id, product_id, warehouse_id, lot_id)
                do update set on_hand = stock_lot_balances.on_hand + excluded.on_hand
                """, lots.stream().map(l -> new Object[] {tenantId, companyId, productId, warehouseId, l.lotId(), tracking, l.quantity()})
                .toList());
    }

    /** @return false when one of them is not there, or not that much of it */
    boolean take(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId, List<Moved> lots) {
        String where = " where tenant_id = ? and company_id = ? and product_id = ? and warehouse_id = ? and lot_id = ? and on_hand ";
        int[] emptied = jdbc.batchUpdate("delete from inventory.stock_lot_balances" + where + "= ?", lots.stream()
                .map(l -> new Object[] {tenantId, companyId, productId, warehouseId, l.lotId(), l.quantity()}).toList());
        List<Object[]> rest = new ArrayList<>();
        for (int i = 0; i < emptied.length; i++) {
            if (emptied[i] == 0) {
                Moved l = lots.get(i);
                rest.add(new Object[] {l.quantity(), tenantId, companyId, productId, warehouseId, l.lotId(), l.quantity()});
            }
        }
        if (rest.isEmpty()) {
            return true;
        }
        for (int changed : jdbc.batchUpdate("update inventory.stock_lot_balances set on_hand = on_hand - ?" + where + "> ?", rest)) {
            if (changed == 0) {
                return false;
            }
        }
        return true;
    }

    /** Is there still enough that has not expired for everything that is promised? */
    boolean coversReserved(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select on_hand - inventory.expired_quantity(tenant_id, company_id, product_id, warehouse_id) >= reserved
                from inventory.stock_balances where tenant_id = ? and company_id = ? and product_id = ? and warehouse_id = ?
                """, Boolean.class, tenantId, companyId, productId, warehouseId));
    }

    // ---------------- reads ----------------

    Map<UUID, List<LotQuantity>> ofMovements(UUID tenantId, Collection<UUID> movementIds) {
        return grouped("m.id = any(?)", tenantId, movementIds);
    }

    /** By document line, for any module to show with its documents. */
    public Map<UUID, List<LotQuantity>> ofDocumentLines(UUID tenantId, List<String> sourceTypes, Collection<UUID> lineIds) {
        return lineIds.isEmpty() ? Map.of() : grouped("m.source_line_id = any(?) and m.source_type = any(?)", tenantId, lineIds,
                (Object) sourceTypes.toArray(new String[0]));
    }

    private Map<UUID, List<LotQuantity>> grouped(String condition, UUID tenantId, Collection<UUID> ids, Object... more) {
        Map<UUID, List<LotQuantity>> found = new HashMap<>();
        List<Object> args = new ArrayList<>(List.of(tenantId, ids.toArray(new UUID[0])));
        args.addAll(List.of(more));
        jdbc.query("select " + (more.length == 0 ? "m.id" : "m.source_line_id") + """
                 as owner, t.code, t.expires_on, abs(x.quantity) as quantity, u.decimal_places
                from inventory.stock_movements m
                join inventory.stock_movement_lots x on x.movement_id = m.id and x.tenant_id = m.tenant_id
                join inventory.lots t on t.id = x.lot_id and t.tenant_id = x.tenant_id
                join inventory.products p on p.id = m.product_id and p.tenant_id = m.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                where m.tenant_id = ? and\s""" + condition + " order by t.expires_on nulls last, t.code", rs -> {
                    found.computeIfAbsent(rs.getObject("owner", UUID.class), k -> new ArrayList<>()).add(new LotQuantity(
                            rs.getString("code"), rs.getObject("expires_on", LocalDate.class),
                            Decimals.atLeast(rs.getBigDecimal("quantity"), rs.getInt("decimal_places"))));
                }, args.toArray());
        return found;
    }

    /** What a warehouse holds of a product, soonest to expire first: the order in which it should leave. */
    List<LotChoice> choices(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId, boolean withExpired, int limit) {
        return jdbc.query("""
                select * from (
                    select t.code, t.expires_on, b.on_hand, u.decimal_places,
                           coalesce(t.expires_on < inventory.local_date(t.company_id, now()), false) as expired
                    from inventory.stock_lot_balances b
                    join inventory.lots t on t.id = b.lot_id and t.tenant_id = b.tenant_id
                    join inventory.products p on p.id = b.product_id and p.tenant_id = b.tenant_id
                    join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                    where b.tenant_id = ? and b.company_id = ? and b.product_id = ? and b.warehouse_id = ?) x
                where ? or not expired order by expires_on nulls last, code limit ?
                """, (rs, i) -> new LotChoice(rs.getString("code"), rs.getObject("expires_on", LocalDate.class), rs.getBoolean("expired"),
                Decimals.atLeast(rs.getBigDecimal("on_hand"), rs.getInt("decimal_places"))),
                tenantId, companyId, productId, warehouseId, withExpired, limit);
    }

    /** expiringWithin: null for everything, otherwise only what expires within that many days, or already has. */
    List<LotView> list(UUID tenantId, UUID companyId, UUID warehouseId, String q, Integer expiringWithin, int limit, long offset) {
        StringBuilder sql = new StringBuilder("""
                select t.id, t.product_id, p.sku, p.name, u.code as uom_code, u.decimal_places, t.tracking, t.code, t.expires_on, t.version,
                       coalesce(t.expires_on < inventory.local_date(t.company_id, now()), false) as expired,
                       b.warehouse_id, w.code as warehouse_code, b.on_hand
                from inventory.stock_lot_balances b
                join inventory.lots t on t.id = b.lot_id and t.tenant_id = b.tenant_id
                join inventory.products p on p.id = b.product_id and p.tenant_id = b.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                join organization.warehouses w on w.id = b.warehouse_id and w.tenant_id = b.tenant_id
                where b.tenant_id = ? and b.company_id = ?
                """);
        List<Object> args = new ArrayList<>(List.of(tenantId, companyId));
        if (warehouseId != null) {
            sql.append(" and b.warehouse_id = ?");
            args.add(warehouseId);
        }
        if (expiringWithin != null) {
            sql.append(" and t.expires_on <= inventory.local_date(t.company_id, now()) + ?");
            args.add(expiringWithin);
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + StockRepository.escapeLike(q.trim()) + "%";
            sql.append(" and (p.sku ilike ? escape '\\' or p.name ilike ? escape '\\' or t.code ilike ? escape '\\')");
            args.addAll(List.of(like, like, like));
        }
        sql.append(" order by t.expires_on nulls last, p.sku, t.code, w.code limit ? offset ?");
        args.addAll(List.of(limit, offset));
        return jdbc.query(sql.toString(), (rs, i) -> new LotView(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class),
                rs.getString("sku"), rs.getString("name"), rs.getString("uom_code"), rs.getString("tracking"), rs.getString("code"),
                rs.getObject("expires_on", LocalDate.class), rs.getBoolean("expired"), rs.getObject("warehouse_id", UUID.class),
                rs.getString("warehouse_code"), Decimals.atLeast(rs.getBigDecimal("on_hand"), rs.getInt("decimal_places")),
                rs.getLong("version")), args.toArray());
    }

    /** Adds every lot up again from the movements and returns those where the snapshot disagrees. */
    List<Discrepancy> reconcile(UUID tenantId, UUID companyId) {
        return jdbc.query("""
                with b as (
                    select lot_id, warehouse_id, on_hand from inventory.stock_lot_balances where tenant_id = ? and company_id = ?),
                m as (
                    select x.lot_id, m.warehouse_id, sum(x.quantity) as total from inventory.stock_movement_lots x
                      join inventory.stock_movements m on m.id = x.movement_id and m.tenant_id = x.tenant_id
                     where x.tenant_id = ? and x.company_id = ? group by x.lot_id, m.warehouse_id),
                d as (
                    select coalesce(b.lot_id, m.lot_id) as lot_id, coalesce(b.warehouse_id, m.warehouse_id) as warehouse_id,
                           coalesce(b.on_hand, 0) as balance, coalesce(m.total, 0) as ledger
                    from b full outer join m on m.lot_id = b.lot_id and m.warehouse_id = b.warehouse_id
                    where coalesce(b.on_hand, 0) <> coalesce(m.total, 0))
                select p.id, p.sku, t.code, d.warehouse_id, w.code as warehouse_code, d.balance, d.ledger
                from d
                join inventory.lots t on t.id = d.lot_id and t.tenant_id = ?
                join inventory.products p on p.id = t.product_id and p.tenant_id = t.tenant_id
                join organization.warehouses w on w.id = d.warehouse_id and w.tenant_id = t.tenant_id
                order by p.sku, t.code, w.code
                """, (rs, i) -> new Discrepancy(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getObject("warehouse_id", UUID.class),
                rs.getString("warehouse_code"), rs.getString("code"), Decimals.plain(rs.getBigDecimal("balance")),
                Decimals.plain(rs.getBigDecimal("ledger"))), tenantId, companyId, tenantId, companyId, tenantId);
    }
}
