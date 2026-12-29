package com.stanford.erp.sales;

import com.stanford.erp.inventory.LotDtos.LotQuantity;
import com.stanford.erp.inventory.LotRepository;
import com.stanford.erp.platform.document.Decimals;
import com.stanford.erp.platform.document.ExchangeTerms;
import com.stanford.erp.platform.document.LineAmounts;
import com.stanford.erp.sales.SalesOrderDtos.OrderSummary;
import com.stanford.erp.sales.SalesOrderDtos.ShipmentLineView;
import com.stanford.erp.sales.SalesOrderDtos.ShipmentView;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Every query filters by tenant explicitly; RLS enforces it regardless. Stock and reservations are only read here:
 * changing them is the inventory module's job.
 */
@Repository
public class SalesOrderRepository {

    /** How the inventory module knows our reservations. */
    static final String SOURCE = "SALES_ORDER";

    /** The order without its lines, with exact numbers for the service to compute with. */
    record Header(UUID id, String number, String status, UUID customerId, String customerCode, String customerName,
                  UUID warehouseId, String warehouseCode, String warehouseName, String currency, BigDecimal exchangeRate,
                  LocalDate orderDate, LocalDate requestedDate, String customerReference, String deliveryAddress,
                  String note, String quoteNumber, LocalDate validUntil, Instant createdAt, String createdBy,
                  String confirmedBy, Instant confirmedAt, String endReason, long version) {}

    record Line(UUID id, int lineNo, UUID productId, String sku, String productName, String tracking, UUID baseUomId, String uomCode,
                int decimalPlaces, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal taxPercent,
                BigDecimal netAmount, BigDecimal taxAmount, BigDecimal shipped, BigDecimal reserved, BigDecimal available) {

        /** Ordered, but neither shipped nor held. */
        BigDecimal uncovered() {
            return quantity.subtract(shipped).subtract(reserved);
        }
    }

    /** Checked content, ready to store. */
    record Content(UUID customerId, UUID warehouseId, ExchangeTerms terms, LocalDate orderDate, LocalDate requestedDate,
                   String customerReference, String deliveryAddress, String note, List<NewLine> lines) {}

    record NewLine(UUID productId, String description, BigDecimal quantity, LineAmounts amounts) {}

    record Existing(UUID id, String requestHash) {}

    private final JdbcTemplate jdbc;
    private final LotRepository lots;

    public SalesOrderRepository(JdbcTemplate jdbc, LotRepository lots) {
        this.jdbc = jdbc;
        this.lots = lots;
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    private static LocalDate date(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    // ---------------- reads ----------------

    public List<OrderSummary> list(UUID tenantId, UUID companyId, String q, String status, boolean onlyBackordered,
                                   int limit, long offset) {
        // A line never holds more than it still needs, so the sums differ exactly when some line is short.
        StringBuilder sql = new StringBuilder("""
                select * from (
                    select o.id, o.number, o.quote_number, c.code, c.name, o.status, o.currency, o.order_date,
                           o.requested_date, u.display_name, o.created_at, l.total,
                           o.status in ('CONFIRMED','PARTIALLY_SHIPPED') and l.open > r.reserved as backordered
                    from sales.sales_orders o
                    join sales.customers c on c.id = o.customer_id and c.tenant_id = o.tenant_id
                    join identity.users u on u.id = o.created_by
                    cross join lateral (
                        select coalesce(sum(net_amount + tax_amount), 0) as total,
                               coalesce(sum(quantity - shipped_quantity), 0) as open
                        from sales.sales_order_lines where tenant_id = o.tenant_id and order_id = o.id) l
                    cross join lateral (
                        select coalesce(sum(quantity), 0) as reserved from inventory.stock_reservations
                        where tenant_id = o.tenant_id and source_type = 'SALES_ORDER' and source_id = o.id) r
                    where o.tenant_id = ? and o.company_id = ?
                ) x where true
                """);
        List<Object> args = new ArrayList<>(List.of(tenantId, companyId));
        if (status != null) {
            sql.append(" and status = ?");
            args.add(status);
        }
        if (onlyBackordered) {
            sql.append(" and backordered");
        }
        if (q != null && !q.isBlank()) {
            String like = CustomerRepository.like(q);
            sql.append(" and (number ilike ? escape '\\' or quote_number ilike ? escape '\\'"
                    + " or code ilike ? escape '\\' or name ilike ? escape '\\')");
            args.addAll(List.of(like, like, like, like));
        }
        sql.append(" order by created_at desc, id desc limit ? offset ?");
        args.addAll(List.of(limit, offset));
        return jdbc.query(sql.toString(), (rs, i) -> new OrderSummary(uuid(rs, "id"), rs.getString("number"),
                rs.getString("quote_number"), rs.getString("code"), rs.getString("name"), rs.getString("status"),
                rs.getBoolean("backordered"), rs.getString("currency"),
                Decimals.money(rs.getBigDecimal("total"), rs.getString("currency")), date(rs, "order_date"),
                date(rs, "requested_date"), rs.getString("display_name")), args.toArray());
    }

    public Optional<Header> find(UUID tenantId, UUID companyId, UUID id) {
        return jdbc.query("""
                select o.*, c.code as customer_code, c.name as customer_name, w.code as warehouse_code,
                       w.name as warehouse_name, u.display_name as created_by_name, k.display_name as confirmed_by_name
                from sales.sales_orders o
                join sales.customers c on c.id = o.customer_id and c.tenant_id = o.tenant_id
                join organization.warehouses w on w.id = o.warehouse_id and w.tenant_id = o.tenant_id
                join identity.users u on u.id = o.created_by
                left join identity.users k on k.id = o.confirmed_by
                where o.tenant_id = ? and o.company_id = ? and o.id = ?
                """, (rs, i) -> new Header(uuid(rs, "id"), rs.getString("number"), rs.getString("status"),
                uuid(rs, "customer_id"), rs.getString("customer_code"), rs.getString("customer_name"),
                uuid(rs, "warehouse_id"), rs.getString("warehouse_code"), rs.getString("warehouse_name"),
                rs.getString("currency"), rs.getBigDecimal("exchange_rate"), date(rs, "order_date"),
                date(rs, "requested_date"), rs.getString("customer_reference"), rs.getString("delivery_address"),
                rs.getString("note"), rs.getString("quote_number"), date(rs, "valid_until"), instant(rs, "created_at"),
                rs.getString("created_by_name"), rs.getString("confirmed_by_name"), instant(rs, "confirmed_at"),
                rs.getString("end_reason"), rs.getLong("version")), tenantId, companyId, id).stream().findFirst();
    }

    /** Every change to an order takes this lock first. Read the order AFTER locking it. */
    public boolean lock(UUID tenantId, UUID companyId, UUID id) {
        return !jdbc.queryForList("select id from sales.sales_orders where tenant_id = ? and company_id = ? and id = ? for update",
                UUID.class, tenantId, companyId, id).isEmpty();
    }

    public List<Line> lines(UUID tenantId, UUID orderId) {
        return jdbc.query("""
                select l.*, p.sku, p.name as product_name, p.tracking, p.base_uom_id, u.code as uom_code, u.decimal_places,
                       coalesce(r.quantity, 0) as reserved,
                       greatest(coalesce(b.on_hand - b.reserved - case when p.tracking = 'BATCH'
                            then inventory.expired_quantity(b.tenant_id, b.company_id, b.product_id, b.warehouse_id) else 0 end, 0), 0) as available
                from sales.sales_order_lines l
                join sales.sales_orders o on o.id = l.order_id and o.tenant_id = l.tenant_id
                join inventory.products p on p.id = l.product_id and p.tenant_id = l.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                left join inventory.stock_reservations r
                       on r.tenant_id = l.tenant_id and r.source_type = 'SALES_ORDER' and r.source_line_id = l.id
                left join inventory.stock_balances b on b.tenant_id = l.tenant_id and b.company_id = l.company_id
                       and b.product_id = l.product_id and b.warehouse_id = o.warehouse_id
                where l.tenant_id = ? and l.order_id = ? order by l.line_no
                """, (rs, i) -> new Line(uuid(rs, "id"), rs.getInt("line_no"), uuid(rs, "product_id"), rs.getString("sku"),
                rs.getString("product_name"), rs.getString("tracking"), uuid(rs, "base_uom_id"), rs.getString("uom_code"), rs.getInt("decimal_places"),
                rs.getString("description"), rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_price"),
                rs.getBigDecimal("tax_percent"), rs.getBigDecimal("net_amount"), rs.getBigDecimal("tax_amount"),
                rs.getBigDecimal("shipped_quantity"), rs.getBigDecimal("reserved"), rs.getBigDecimal("available")),
                tenantId, orderId);
    }

    public Optional<Existing> findOrderByKey(UUID tenantId, String key) {
        return existing("select id, request_hash from sales.sales_orders where tenant_id = ? and idempotency_key = ?", tenantId, key);
    }

    public Optional<Existing> findShipmentByKey(UUID tenantId, String key) {
        return existing("select id, request_hash from sales.shipments where tenant_id = ? and idempotency_key = ?", tenantId, key);
    }

    private Optional<Existing> existing(String sql, UUID tenantId, String key) {
        return jdbc.query(sql, (rs, i) -> new Existing(uuid(rs, "id"), rs.getString("request_hash")), tenantId, key)
                .stream().findFirst();
    }

    /** The shipments of an order, oldest first, each with its lines. */
    public List<ShipmentView> shipments(UUID tenantId, UUID orderId) {
        Map<UUID, List<LotQuantity>> moved = lots.ofDocumentLines(tenantId, List.of("SHIPMENT"), jdbc.queryForList(
                "select id from sales.shipment_lines where tenant_id = ? and order_id = ?", UUID.class, tenantId, orderId));
        Map<UUID, List<ShipmentLineView>> lines = new HashMap<>();
        jdbc.query("""
                select s.id, s.shipment_id, s.order_line_id, p.sku, p.name, u.code as uom_code, u.decimal_places, s.quantity
                from sales.shipment_lines s
                join sales.sales_order_lines l on l.id = s.order_line_id and l.tenant_id = s.tenant_id
                join inventory.products p on p.id = l.product_id and p.tenant_id = l.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                where s.tenant_id = ? and s.order_id = ? order by l.line_no
                """, rs -> {
                    lines.computeIfAbsent(uuid(rs, "shipment_id"), k -> new ArrayList<>()).add(new ShipmentLineView(
                            uuid(rs, "id"), uuid(rs, "order_line_id"), rs.getString("sku"), rs.getString("name"),
                            rs.getString("uom_code"), Decimals.atLeast(rs.getBigDecimal("quantity"), rs.getInt("decimal_places")),
                            moved.getOrDefault(uuid(rs, "id"), List.of())));
                }, tenantId, orderId);
        return jdbc.query("""
                select s.*, u.display_name from sales.shipments s join identity.users u on u.id = s.created_by
                where s.tenant_id = ? and s.order_id = ? order by s.created_at, s.number
                """, (rs, i) -> new ShipmentView(uuid(rs, "id"), rs.getString("number"), instant(rs, "shipped_at"),
                rs.getString("carrier"), rs.getString("tracking_number"), rs.getString("note"),
                rs.getString("display_name"), lines.getOrDefault(uuid(rs, "id"), List.of())), tenantId, orderId);
    }

    // ---------------- writes ----------------

    public UUID insert(UUID tenantId, UUID companyId, UUID userId, String number, Content c, String idempotencyKey,
                       String requestHash) {
        UUID id = jdbc.queryForObject("""
                insert into sales.sales_orders
                  (tenant_id, company_id, number, customer_id, warehouse_id, currency, exchange_rate, order_date,
                   requested_date, customer_reference, delivery_address, note, idempotency_key, request_hash,
                   created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, number, c.customerId(), c.warehouseId(), c.terms().currency(),
                c.terms().rate(), c.orderDate(), c.requestedDate(), c.customerReference(), c.deliveryAddress(), c.note(),
                idempotencyKey, requestHash, userId, userId);
        insertLines(tenantId, companyId, id, c.lines());
        return id;
    }

    public void updateContent(UUID tenantId, UUID companyId, UUID id, UUID userId, Content c) {
        jdbc.update("""
                update sales.sales_orders
                   set customer_id = ?, warehouse_id = ?, currency = ?, exchange_rate = ?, order_date = ?,
                       requested_date = ?, customer_reference = ?, delivery_address = ?, note = ?,
                       updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and id = ?
                """, c.customerId(), c.warehouseId(), c.terms().currency(), c.terms().rate(), c.orderDate(),
                c.requestedDate(), c.customerReference(), c.deliveryAddress(), c.note(), userId, tenantId, id);
        jdbc.update("delete from sales.sales_order_lines where tenant_id = ? and order_id = ?", tenantId, id);
        insertLines(tenantId, companyId, id, c.lines());
    }

    private void insertLines(UUID tenantId, UUID companyId, UUID orderId, List<NewLine> lines) {
        List<Object[]> rows = new ArrayList<>();
        for (NewLine l : lines) {
            rows.add(new Object[] {tenantId, companyId, orderId, rows.size() + 1, l.productId(), l.description(),
                    l.quantity(), l.amounts().unitPrice(), l.amounts().taxPercent(), l.amounts().net(), l.amounts().tax()});
        }
        jdbc.batchUpdate("""
                insert into sales.sales_order_lines
                  (tenant_id, company_id, order_id, line_no, product_id, description, quantity, unit_price, tax_percent,
                   net_amount, tax_amount)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rows);
    }

    /** quoteNumber and validUntil are both null when a quotation is withdrawn for changes. */
    public void setQuote(UUID tenantId, UUID id, UUID userId, String status, String quoteNumber, LocalDate validUntil) {
        jdbc.update("""
                update sales.sales_orders
                   set status = ?, quote_number = ?, valid_until = ?, updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and id = ?
                """, status, quoteNumber, validUntil, userId, tenantId, id);
    }

    public void confirm(UUID tenantId, UUID id, UUID userId) {
        jdbc.update("""
                update sales.sales_orders
                   set status = 'CONFIRMED', confirmed_by = ?, confirmed_at = now(), updated_by = ?, updated_at = now(),
                       version = version + 1
                 where tenant_id = ? and id = ?
                """, userId, userId, tenantId, id);
    }

    public void end(UUID tenantId, UUID id, UUID userId, String status, String reason) {
        jdbc.update("""
                update sales.sales_orders
                   set status = ?, end_reason = ?, updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and id = ?
                """, status, reason, userId, tenantId, id);
    }

    /** Follows from the lines: everything has shipped, or only part of it. */
    public void setShippingStatus(UUID tenantId, UUID id, UUID userId) {
        jdbc.update("""
                update sales.sales_orders o
                   set status = (select case when bool_and(l.shipped_quantity = l.quantity) then 'SHIPPED'
                                             else 'PARTIALLY_SHIPPED' end
                                   from sales.sales_order_lines l where l.tenant_id = o.tenant_id and l.order_id = o.id),
                       updated_by = ?, updated_at = now(), version = version + 1
                 where o.tenant_id = ? and o.id = ?
                """, userId, tenantId, id);
    }

    public UUID insertShipment(UUID tenantId, UUID companyId, UUID userId, String number, UUID orderId, UUID warehouseId,
                               Instant shippedAt, String carrier, String trackingNumber, String note,
                               String idempotencyKey, String requestHash) {
        return jdbc.queryForObject("""
                insert into sales.shipments
                  (tenant_id, company_id, number, order_id, warehouse_id, shipped_at, carrier, tracking_number, note,
                   idempotency_key, request_hash, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, number, orderId, warehouseId,
                OffsetDateTime.ofInstant(shippedAt, ZoneOffset.UTC), carrier, trackingNumber, note, idempotencyKey,
                requestHash, userId);
    }

    /** Records the line and adds it to the order line's shipped total. */
    public UUID insertShipmentLine(UUID tenantId, UUID companyId, UUID orderId, UUID shipmentId, UUID orderLineId,
                                   BigDecimal quantity) {
        jdbc.update("""
                update sales.sales_order_lines set shipped_quantity = shipped_quantity + ? where tenant_id = ? and id = ?
                """, quantity, tenantId, orderLineId);
        return jdbc.queryForObject("""
                insert into sales.shipment_lines (tenant_id, company_id, order_id, shipment_id, order_line_id, quantity)
                values (?, ?, ?, ?, ?, ?) returning id
                """, UUID.class, tenantId, companyId, orderId, shipmentId, orderLineId, quantity);
    }
}
