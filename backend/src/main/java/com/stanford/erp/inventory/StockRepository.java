package com.stanford.erp.inventory;

import com.stanford.erp.inventory.StockDtos.BalanceView;
import com.stanford.erp.inventory.StockDtos.Discrepancy;
import com.stanford.erp.inventory.StockDtos.MovementView;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * The ledger and its snapshot. Writes touch only inventory tables; the joins to product and warehouse names are
 * read-only, for display. Every query filters by tenant explicitly; RLS enforces it regardless.
 */
@Repository
public class StockRepository {

    private static final String MOVEMENT_SELECT = """
            select m.id, m.product_id, p.sku, p.name as product_name, m.warehouse_id, w.code as warehouse_code,
                   w.name as warehouse_name, m.movement_type, m.quantity, u.decimal_places, m.transfer_id, m.note,
                   m.occurred_at, m.created_at, usr.display_name as created_by, m.source_type, m.source_id,
                   m.source_number
            from inventory.stock_movements m
            join inventory.products p on p.id = m.product_id and p.tenant_id = m.tenant_id
            join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
            join organization.warehouses w on w.id = m.warehouse_id and w.tenant_id = m.tenant_id
            join identity.users usr on usr.id = m.created_by
            """;

    private static final RowMapper<MovementView> MOVEMENT = (rs, i) -> new MovementView(
            rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class), rs.getString("sku"),
            rs.getString("product_name"), rs.getObject("warehouse_id", UUID.class), rs.getString("warehouse_code"),
            rs.getString("warehouse_name"), rs.getString("movement_type"),
            display(rs.getBigDecimal("quantity"), rs.getInt("decimal_places")),
            rs.getObject("transfer_id", UUID.class), rs.getString("note"),
            rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getString("created_by"),
            rs.getString("source_type"), rs.getObject("source_id", UUID.class), rs.getString("source_number"),
            List.of());

    private static final RowMapper<BalanceView> BALANCE = (rs, i) -> new BalanceView(
            rs.getObject("product_id", UUID.class), rs.getString("sku"), rs.getString("product_name"),
            rs.getString("tracking"), rs.getString("uom_code"), rs.getInt("decimal_places"), rs.getObject("warehouse_id", UUID.class),
            rs.getString("warehouse_code"), rs.getString("warehouse_name"),
            display(rs.getBigDecimal("on_hand"), rs.getInt("decimal_places")),
            display(rs.getBigDecimal("reserved"), rs.getInt("decimal_places")),
            display(rs.getBigDecimal("expired"), rs.getInt("decimal_places")),
            display(rs.getBigDecimal("on_hand").subtract(rs.getBigDecimal("reserved")).subtract(rs.getBigDecimal("expired")),
                    rs.getInt("decimal_places")));

    private final JdbcTemplate jdbc;

    public StockRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Exact text with at least the unit's decimals: 2.5 kg shows as "2.500", 12 pieces as "12". Never scientific. */
    static String display(BigDecimal value, int decimalPlaces) {
        BigDecimal v = value.stripTrailingZeros();
        if (v.scale() < decimalPlaces) {
            v = v.setScale(decimalPlaces);
        }
        return v.toPlainString();
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    // ---------------- the snapshot ----------------

    /**
     * Adds stock. An UPSERT: the first receipt creates the row. (Decreases cannot use this form: PostgreSQL checks the
     * non-negative constraint on the proposed row before it looks for a conflict.)
     */
    public void increase(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId, BigDecimal quantity) {
        jdbc.update("""
                insert into inventory.stock_balances (tenant_id, company_id, product_id, warehouse_id, on_hand)
                values (?, ?, ?, ?, ?)
                on conflict (tenant_id, company_id, product_id, warehouse_id)
                do update set on_hand = stock_balances.on_hand + excluded.on_hand, updated_at = now(),
                              version = stock_balances.version + 1
                """, tenantId, companyId, productId, warehouseId, quantity);
    }

    /**
     * Removes stock with an atomic conditional update. Concurrent callers queue on the row lock, so each sees the
     * balance left by the one before. A shortfall raises the non-negative constraint violation.
     *
     * @return false when there is no balance row at all (nothing was ever in stock)
     */
    public boolean decrease(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId, BigDecimal quantity) {
        return jdbc.update("""
                update inventory.stock_balances
                   set on_hand = on_hand - ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and company_id = ? and product_id = ? and warehouse_id = ?
                """, quantity, tenantId, companyId, productId, warehouseId) == 1;
    }

    // ---------------- reservations ----------------

    /**
     * What is neither promised to anyone nor expired. Locks the balance row until commit. Empty when there was never any
     * stock. Two statements on purpose: one that had to wait for the lock would still see the batches as they were before.
     */
    public Optional<BigDecimal> lockAvailable(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId) {
        jdbc.queryForList("""
                select 1 from inventory.stock_balances
                where tenant_id = ? and company_id = ? and product_id = ? and warehouse_id = ? for update
                """, Integer.class, tenantId, companyId, productId, warehouseId);
        return jdbc.queryForList("""
                select on_hand - reserved - inventory.expired_quantity(tenant_id, company_id, product_id, warehouse_id)
                from inventory.stock_balances
                where tenant_id = ? and company_id = ? and product_id = ? and warehouse_id = ?
                """, BigDecimal.class, tenantId, companyId, productId, warehouseId).stream().findFirst();
    }

    /** quantity is negative when stock is let go. */
    public void addReserved(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId, BigDecimal quantity) {
        jdbc.update("""
                update inventory.stock_balances
                   set reserved = reserved + ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and company_id = ? and product_id = ? and warehouse_id = ?
                """, quantity, tenantId, companyId, productId, warehouseId);
    }

    /** Takes reserved stock out of the warehouse: both totals fall together. */
    public void decreaseReserved(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId, BigDecimal quantity) {
        jdbc.update("""
                update inventory.stock_balances
                   set on_hand = on_hand - ?, reserved = reserved - ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and company_id = ? and product_id = ? and warehouse_id = ?
                """, quantity, quantity, tenantId, companyId, productId, warehouseId);
    }

    public void addReservation(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId, String sourceType,
                               UUID sourceId, UUID sourceLineId, BigDecimal quantity) {
        jdbc.update("""
                insert into inventory.stock_reservations
                  (tenant_id, company_id, product_id, warehouse_id, source_type, source_id, source_line_id, quantity)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (tenant_id, source_type, source_line_id)
                do update set quantity = stock_reservations.quantity + excluded.quantity, updated_at = now()
                """, tenantId, companyId, productId, warehouseId, sourceType, sourceId, sourceLineId, quantity);
    }

    /** The row disappears with the last unit it holds. */
    public void reduceReservation(UUID tenantId, String sourceType, UUID sourceLineId, BigDecimal quantity) {
        int emptied = jdbc.update("""
                delete from inventory.stock_reservations
                where tenant_id = ? and source_type = ? and source_line_id = ? and quantity = ?
                """, tenantId, sourceType, sourceLineId, quantity);
        if (emptied == 0) {
            jdbc.update("""
                    update inventory.stock_reservations set quantity = quantity - ?, updated_at = now()
                    where tenant_id = ? and source_type = ? and source_line_id = ?
                    """, quantity, tenantId, sourceType, sourceLineId);
        }
    }

    /** In product order, the order in which balance rows are always locked. */
    public List<StockService.Reservation> reservations(UUID tenantId, String sourceType, UUID sourceId) {
        return jdbc.query("""
                select source_line_id, product_id, warehouse_id, quantity from inventory.stock_reservations
                where tenant_id = ? and source_type = ? and source_id = ? order by product_id::text, warehouse_id::text
                """, (rs, i) -> new StockService.Reservation(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getBigDecimal(4)), tenantId, sourceType, sourceId);
    }

    // ---------------- the ledger ----------------

    public UUID insertMovement(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId, String type,
                               BigDecimal signedQuantity, BigDecimal unitCost, UUID transferId, String note, String idempotencyKey,
                               Instant occurredAt, UUID userId, String requestId) {
        return jdbc.queryForObject("""
                insert into inventory.stock_movements
                  (tenant_id, company_id, product_id, warehouse_id, movement_type, quantity, unit_cost, transfer_id,
                   note, idempotency_key, occurred_at, created_by, request_id)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, productId, warehouseId, type, signedQuantity, unitCost, transferId, note,
                idempotencyKey, OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC), userId, requestId);
    }

    /** A movement caused by a document. The unique source line means it can only ever be posted once. */
    public UUID insertDocumentMovement(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId,
                                       String type, BigDecimal signedQuantity, BigDecimal unitCost, String sourceType, UUID sourceId,
                                       UUID sourceLineId, String sourceNumber, String note, Instant occurredAt,
                                       UUID userId, String requestId) {
        return jdbc.queryForObject("""
                insert into inventory.stock_movements
                  (tenant_id, company_id, product_id, warehouse_id, movement_type, quantity, unit_cost, source_type,
                   source_id, source_line_id, source_number, note, occurred_at, created_by, request_id)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, productId, warehouseId, type, signedQuantity, unitCost, sourceType, sourceId,
                sourceLineId, sourceNumber, note, OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC), userId, requestId);
    }

    /**
     * Has this stock been corrected since that value entry by anything but this count? lotId: only corrections of that lot
     * matter; null for an untracked product. The caller holds the product's value lock.
     */
    boolean correctedSince(UUID tenantId, UUID companyId, UUID productId, UUID warehouseId, UUID lotId, long valueEntryNo, UUID countId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from inventory.stock_value_entries e
                                 join inventory.stock_movements m on m.id = e.movement_id and m.tenant_id = e.tenant_id
                                where e.tenant_id = ? and e.company_id = ? and e.product_id = ? and e.entry_no > ?
                                  and m.warehouse_id = ? and m.movement_type = 'ADJUSTMENT' and m.source_id is distinct from ?
                                  and (?::uuid is null or exists (
                                        select 1 from inventory.stock_movement_lots x
                                         where x.tenant_id = m.tenant_id and x.movement_id = m.id and x.lot_id = ?::uuid)))
                """, Boolean.class, tenantId, companyId, productId, valueEntryNo, warehouseId, countId, lotId, lotId));
    }

    public Optional<MovementView> findMovement(UUID tenantId, UUID id) {
        return jdbc.query(MOVEMENT_SELECT + " where m.tenant_id = ? and m.id = ?", MOVEMENT, tenantId, id)
                .stream().findFirst();
    }

    public Optional<MovementView> findByIdempotencyKey(UUID tenantId, String key) {
        return jdbc.query(MOVEMENT_SELECT + " where m.tenant_id = ? and m.idempotency_key = ?", MOVEMENT, tenantId, key)
                .stream().findFirst();
    }

    /** The cost given with a movement, if there was one. */
    public Optional<BigDecimal> givenUnitCost(UUID tenantId, UUID movementId) {
        return Optional.ofNullable(jdbc.queryForObject("select unit_cost from inventory.stock_movements where tenant_id = ? and id = ?",
                BigDecimal.class, tenantId, movementId));
    }

    public List<MovementView> findTransferLegs(UUID tenantId, UUID transferId) {
        return jdbc.query(MOVEMENT_SELECT + " where m.tenant_id = ? and m.transfer_id = ?", MOVEMENT,
                tenantId, transferId);
    }

    public List<MovementView> listMovements(UUID tenantId, UUID companyId, UUID warehouseId, UUID productId,
                                            UUID lotId, String type, int limit, long offset) {
        StringBuilder sql = new StringBuilder(MOVEMENT_SELECT).append(" where m.tenant_id = ? and m.company_id = ?");
        List<Object> args = new ArrayList<>(List.of(tenantId, companyId));
        if (warehouseId != null) {
            sql.append(" and m.warehouse_id = ?");
            args.add(warehouseId);
        }
        if (productId != null) {
            sql.append(" and m.product_id = ?");
            args.add(productId);
        }
        if (lotId != null) {
            sql.append(" and m.id in (select movement_id from inventory.stock_movement_lots where tenant_id = m.tenant_id and lot_id = ?)");
            args.add(lotId);
        }
        if (type != null) {
            sql.append(" and m.movement_type = ?");
            args.add(type);
        }
        sql.append(" order by m.created_at desc, m.id desc limit ? offset ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), MOVEMENT, args.toArray());
    }

    // ---------------- reads ----------------

    static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public List<BalanceView> listBalances(UUID tenantId, UUID companyId, UUID warehouseId, UUID productId, String q,
                                          boolean includeZero, int limit, long offset) {
        StringBuilder sql = new StringBuilder("""
                select b.product_id, p.sku, p.name as product_name, p.tracking, u.code as uom_code, u.decimal_places,
                       b.warehouse_id, w.code as warehouse_code, w.name as warehouse_name, b.on_hand, b.reserved,
                       case when p.tracking = 'BATCH'
                            then inventory.expired_quantity(b.tenant_id, b.company_id, b.product_id, b.warehouse_id) else 0 end as expired
                from inventory.stock_balances b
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
        if (productId != null) {
            sql.append(" and b.product_id = ?");
            args.add(productId);
        }
        if (!includeZero) {
            sql.append(" and b.on_hand <> 0");
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + escapeLike(q.trim()) + "%";
            sql.append(" and (p.sku ilike ? escape '\\' or p.name ilike ? escape '\\')");
            args.add(like);
            args.add(like);
        }
        sql.append(" order by p.sku, w.code limit ? offset ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), BALANCE, args.toArray());
    }

    /** Rebuilds every total from the ledger and returns the rows where the snapshot disagrees. Empty means consistent. */
    public List<Discrepancy> reconcile(UUID tenantId, UUID companyId) {
        return jdbc.query("""
                with b as (
                    select product_id, warehouse_id, on_hand from inventory.stock_balances
                     where tenant_id = ? and company_id = ?),
                m as (
                    select product_id, warehouse_id, sum(quantity) as total from inventory.stock_movements
                     where tenant_id = ? and company_id = ? group by product_id, warehouse_id),
                d as (
                    select coalesce(b.product_id, m.product_id) as product_id,
                           coalesce(b.warehouse_id, m.warehouse_id) as warehouse_id,
                           coalesce(b.on_hand, 0) as balance, coalesce(m.total, 0) as ledger
                    from b full outer join m on m.product_id = b.product_id and m.warehouse_id = b.warehouse_id
                    where coalesce(b.on_hand, 0) <> coalesce(m.total, 0))
                select d.product_id, p.sku, d.warehouse_id, w.code as warehouse_code, d.balance, d.ledger
                from d
                join inventory.products p on p.id = d.product_id and p.tenant_id = ?
                join organization.warehouses w on w.id = d.warehouse_id and w.tenant_id = ?
                order by p.sku, w.code
                """, (rs, i) -> new Discrepancy(
                        rs.getObject("product_id", UUID.class), rs.getString("sku"), rs.getObject("warehouse_id", UUID.class),
                        rs.getString("warehouse_code"), null, plain(rs.getBigDecimal("balance")), plain(rs.getBigDecimal("ledger"))),
                tenantId, companyId, tenantId, companyId, tenantId, tenantId);
    }
}