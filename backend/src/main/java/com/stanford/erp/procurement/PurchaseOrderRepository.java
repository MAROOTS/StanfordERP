package com.stanford.erp.procurement;

import com.stanford.erp.procurement.PurchaseOrderDtos.OrderLineView;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderSummary;
import com.stanford.erp.procurement.PurchaseOrderDtos.ReceiptLineView;
import com.stanford.erp.procurement.PurchaseOrderDtos.ReceiptView;
import com.stanford.erp.procurement.PurchaseOrderDtos.SettingsView;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Every query filters by tenant explicitly. RLS enforces it regardless. */
@Repository
public class PurchaseOrderRepository {

    /** The order without its lines, with exact numbers for the service to compute with. */
    record Header(UUID id, String number, String status, UUID supplierId, String supplierCode, String supplierName,
                  UUID warehouseId, String warehouseCode, String warehouseName, String currency, BigDecimal exchangeRate,
                  LocalDate orderDate, LocalDate expectedDate, String note, Instant createdAt, UUID createdById,
                  String createdBy, UUID editedById, String approvedBy, Instant approvedAt, boolean selfApproved,
                  String endReason, long version) {}

    record Line(UUID id, int lineNo, UUID productId, String sku, String productName, UUID baseUomId, String uomCode,
                int decimalPlaces, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal taxPercent,
                BigDecimal netAmount, BigDecimal taxAmount, BigDecimal maxReceivable, BigDecimal received) {}

    record NewLine(UUID productId, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal taxPercent,
                   BigDecimal netAmount, BigDecimal taxAmount) {}

    /** A document found by its idempotency key. */
    record Existing(UUID id, UUID companyId, UUID orderId, String requestHash) {}

    private static final RowMapper<Header> HEADER = (rs, i) -> new Header(
            uuid(rs, "id"), rs.getString("number"), rs.getString("status"),
            uuid(rs, "supplier_id"), rs.getString("supplier_code"), rs.getString("supplier_name"),
            uuid(rs, "warehouse_id"), rs.getString("warehouse_code"), rs.getString("warehouse_name"),
            rs.getString("currency"), rs.getBigDecimal("exchange_rate"),
            rs.getObject("order_date", LocalDate.class), rs.getObject("expected_date", LocalDate.class),
            rs.getString("note"), instant(rs, "created_at"), uuid(rs, "created_by"), rs.getString("created_by_name"),
            uuid(rs, "edited_by"), rs.getString("approved_by_name"), instant(rs, "approved_at"),
            rs.getBoolean("self_approved"), rs.getString("end_reason"), rs.getLong("version"));

    private static final RowMapper<Line> LINE = (rs, i) -> new Line(
            uuid(rs, "id"), rs.getInt("line_no"), uuid(rs, "product_id"), rs.getString("sku"),
            rs.getString("product_name"), uuid(rs, "base_uom_id"), rs.getString("uom_code"), rs.getInt("decimal_places"),
            rs.getString("description"), rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_price"),
            rs.getBigDecimal("tax_percent"), rs.getBigDecimal("net_amount"), rs.getBigDecimal("tax_amount"),
            rs.getBigDecimal("max_receivable"), rs.getBigDecimal("received_quantity"));

    private final JdbcTemplate jdbc;

    public PurchaseOrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    // ---------------- settings and numbers ----------------

    /** No row means the defaults, at version 0. */
    public SettingsView settings(UUID tenantId, UUID companyId) {
        return jdbc.query("""
                select allow_self_approval, over_receipt_percent, version
                from procurement.settings where tenant_id = ? and company_id = ?
                """, (rs, i) -> new SettingsView(rs.getBoolean(1), Decimals.plain(rs.getBigDecimal(2)), rs.getLong(3)),
                tenantId, companyId).stream().findFirst().orElse(new SettingsView(false, "0", 0));
    }

    /** @return rows changed: 0 means the version moved on */
    public int saveSettings(UUID tenantId, UUID companyId, UUID userId, boolean allowSelfApproval,
                            BigDecimal overReceiptPercent, long version) {
        if (version == 0) {
            return jdbc.update("""
                    insert into procurement.settings (tenant_id, company_id, allow_self_approval, over_receipt_percent, updated_by)
                    values (?, ?, ?, ?, ?) on conflict do nothing
                    """, tenantId, companyId, allowSelfApproval, overReceiptPercent, userId);
        }
        return jdbc.update("""
                update procurement.settings
                   set allow_self_approval = ?, over_receipt_percent = ?, updated_by = ?, updated_at = now(),
                       version = version + 1
                 where tenant_id = ? and company_id = ? and version = ?
                """, allowSelfApproval, overReceiptPercent, userId, tenantId, companyId, version);
    }

    /** Holds the counter row until commit: numbers are handed out one at a time, and a rollback gives the number back. */
    public String nextNumber(UUID tenantId, UUID companyId, String documentType, int period) {
        Long next = jdbc.queryForObject("""
                insert into procurement.document_numbers (tenant_id, company_id, document_type, period, last_number)
                values (?, ?, ?, ?, 1)
                on conflict (tenant_id, company_id, document_type, period)
                do update set last_number = document_numbers.last_number + 1
                returning last_number
                """, Long.class, tenantId, companyId, documentType, period);
        return "%s-%d-%05d".formatted(documentType, period, next);
    }

    // ---------------- orders ----------------

    public List<OrderSummary> list(UUID tenantId, UUID companyId, String q, String status, int limit, long offset) {
        StringBuilder sql = new StringBuilder("""
                select o.id, o.number, s.code, s.name, o.status, o.currency, o.order_date, o.expected_date,
                       u.display_name,
                       (select sum(l.net_amount + l.tax_amount) from procurement.purchase_order_lines l
                         where l.tenant_id = o.tenant_id and l.order_id = o.id) as total
                from procurement.purchase_orders o
                join procurement.suppliers s on s.id = o.supplier_id and s.tenant_id = o.tenant_id
                join identity.users u on u.id = o.created_by
                where o.tenant_id = ? and o.company_id = ?
                """);
        List<Object> args = new ArrayList<>(List.of(tenantId, companyId));
        if (status != null) {
            sql.append(" and o.status = ?");
            args.add(status);
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + escapeLike(q.trim()) + "%";
            sql.append(" and (o.number ilike ? escape '\\' or s.code ilike ? escape '\\' or s.name ilike ? escape '\\')");
            args.addAll(List.of(like, like, like));
        }
        sql.append(" order by o.created_at desc, o.id desc limit ? offset ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), (rs, i) -> new OrderSummary(uuid(rs, "id"), rs.getString("number"),
                rs.getString("code"), rs.getString("name"), rs.getString("status"), rs.getString("currency"),
                Decimals.money(rs.getBigDecimal("total"), rs.getString("currency")),
                rs.getObject("order_date", LocalDate.class), rs.getObject("expected_date", LocalDate.class),
                rs.getString("display_name")), args.toArray());
    }

    public Optional<Header> find(UUID tenantId, UUID companyId, UUID id) {
        return jdbc.query("""
                select o.*, s.code as supplier_code, s.name as supplier_name, w.code as warehouse_code,
                       w.name as warehouse_name, c.display_name as created_by_name, a.display_name as approved_by_name
                from procurement.purchase_orders o
                join procurement.suppliers s on s.id = o.supplier_id and s.tenant_id = o.tenant_id
                join organization.warehouses w on w.id = o.warehouse_id and w.tenant_id = o.tenant_id
                join identity.users c on c.id = o.created_by
                left join identity.users a on a.id = o.approved_by
                where o.tenant_id = ? and o.company_id = ? and o.id = ?
                """, HEADER, tenantId, companyId, id).stream().findFirst();
    }

    /**
     * Every change to an order takes this lock first, so changes to one order happen one after another. Read the order
     * AFTER locking it: anything read earlier may be out of date.
     */
    public boolean lock(UUID tenantId, UUID companyId, UUID id) {
        return !jdbc.queryForList("""
                select id from procurement.purchase_orders where tenant_id = ? and company_id = ? and id = ? for update
                """, UUID.class, tenantId, companyId, id).isEmpty();
    }

    public List<Line> lines(UUID tenantId, UUID orderId) {
        return jdbc.query("""
                select l.*, p.sku, p.name as product_name, p.base_uom_id, u.code as uom_code, u.decimal_places
                from procurement.purchase_order_lines l
                join inventory.products p on p.id = l.product_id and p.tenant_id = l.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                where l.tenant_id = ? and l.order_id = ? order by l.line_no
                """, LINE, tenantId, orderId);
    }

    public Optional<Existing> findOrderByKey(UUID tenantId, String key) {
        return jdbc.query("""
                select id, company_id, request_hash from procurement.purchase_orders
                where tenant_id = ? and idempotency_key = ?
                """, (rs, i) -> new Existing(uuid(rs, "id"), uuid(rs, "company_id"), uuid(rs, "id"),
                rs.getString("request_hash")), tenantId, key).stream().findFirst();
    }

    public UUID insert(UUID tenantId, UUID companyId, UUID userId, String number, UUID supplierId, UUID warehouseId,
                       String currency, BigDecimal rate, LocalDate orderDate, LocalDate expectedDate, String note,
                       String idempotencyKey, String requestHash) {
        return jdbc.queryForObject("""
                insert into procurement.purchase_orders
                  (tenant_id, company_id, number, supplier_id, warehouse_id, currency, exchange_rate, order_date,
                   expected_date, note, idempotency_key, request_hash, created_by, edited_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, number, supplierId, warehouseId, currency, rate, orderDate,
                expectedDate, note, idempotencyKey, requestHash, userId, userId, userId);
    }

    public void updateContent(UUID tenantId, UUID id, UUID userId, UUID supplierId, UUID warehouseId, String currency,
                              BigDecimal rate, LocalDate orderDate, LocalDate expectedDate, String note) {
        jdbc.update("""
                update procurement.purchase_orders
                   set supplier_id = ?, warehouse_id = ?, currency = ?, exchange_rate = ?, order_date = ?,
                       expected_date = ?, note = ?, edited_by = ?, updated_by = ?, updated_at = now(),
                       version = version + 1
                 where tenant_id = ? and id = ?
                """, supplierId, warehouseId, currency, rate, orderDate, expectedDate, note, userId, userId, tenantId, id);
    }

    public void replaceLines(UUID tenantId, UUID companyId, UUID orderId, List<NewLine> lines) {
        jdbc.update("delete from procurement.purchase_order_lines where tenant_id = ? and order_id = ?", tenantId, orderId);
        List<Object[]> rows = new ArrayList<>();
        for (NewLine l : lines) {
            rows.add(new Object[] {tenantId, companyId, orderId, rows.size() + 1, l.productId(), l.description(),
                    l.quantity(), l.unitPrice(), l.taxPercent(), l.netAmount(), l.taxAmount()});
        }
        jdbc.batchUpdate("""
                insert into procurement.purchase_order_lines
                  (tenant_id, company_id, order_id, line_no, product_id, description, quantity, unit_price, tax_percent,
                   net_amount, tax_amount)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rows);
    }

    public void setMaxReceivable(UUID tenantId, UUID lineId, BigDecimal max) {
        jdbc.update("update procurement.purchase_order_lines set max_receivable = ? where tenant_id = ? and id = ?",
                max, tenantId, lineId);
    }

    public void approve(UUID tenantId, UUID id, UUID userId, boolean selfApproved) {
        jdbc.update("""
                update procurement.purchase_orders
                   set status = 'APPROVED', approved_by = ?, approved_at = now(), self_approved = ?,
                       updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and id = ?
                """, userId, selfApproved, userId, tenantId, id);
    }

    public void setStatus(UUID tenantId, UUID id, UUID userId, String status, String endReason) {
        jdbc.update("""
                update procurement.purchase_orders
                   set status = ?, end_reason = ?, updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and id = ?
                """, status, endReason, userId, tenantId, id);
    }

    /** Follows from the lines: everything has arrived, something has, or nothing has. */
    public void setReceivingStatus(UUID tenantId, UUID id, UUID userId) {
        jdbc.update("""
                update procurement.purchase_orders o
                   set status = (select case when bool_and(l.received_quantity >= l.quantity) then 'RECEIVED'
                                             when bool_or(l.received_quantity > 0) then 'PARTIALLY_RECEIVED'
                                             else 'APPROVED' end
                                   from procurement.purchase_order_lines l
                                  where l.tenant_id = o.tenant_id and l.order_id = o.id),
                       updated_by = ?, updated_at = now(), version = version + 1
                 where o.tenant_id = ? and o.id = ?
                """, userId, tenantId, id);
    }

    // ---------------- receipts ----------------

    public Optional<Existing> findReceiptByKey(UUID tenantId, String key) {
        return jdbc.query("""
                select id, company_id, order_id, request_hash from procurement.goods_receipts
                where tenant_id = ? and idempotency_key = ?
                """, (rs, i) -> new Existing(uuid(rs, "id"), uuid(rs, "company_id"), uuid(rs, "order_id"),
                rs.getString("request_hash")), tenantId, key).stream().findFirst();
    }

    public UUID insertReceipt(UUID tenantId, UUID companyId, UUID userId, String number, UUID orderId, UUID warehouseId,
                              Instant receivedAt, String deliveryNote, String note, String idempotencyKey,
                              String requestHash) {
        return jdbc.queryForObject("""
                insert into procurement.goods_receipts
                  (tenant_id, company_id, number, order_id, warehouse_id, received_at, delivery_note, note,
                   idempotency_key, request_hash, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, number, orderId, warehouseId,
                OffsetDateTime.ofInstant(receivedAt, ZoneOffset.UTC), deliveryNote, note, idempotencyKey, requestHash, userId);
    }

    public UUID insertReceiptLine(UUID tenantId, UUID companyId, UUID orderId, UUID receiptId, UUID orderLineId,
                                  BigDecimal quantity, BigDecimal unitCost) {
        return jdbc.queryForObject("""
                insert into procurement.goods_receipt_lines
                  (tenant_id, company_id, order_id, receipt_id, order_line_id, quantity, unit_cost)
                values (?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, orderId, receiptId, orderLineId, quantity, unitCost);
    }

    /** quantity is negative when goods are taken back. */
    public void addReceived(UUID tenantId, UUID orderLineId, BigDecimal quantity) {
        jdbc.update("""
                update procurement.purchase_order_lines set received_quantity = received_quantity + ?
                where tenant_id = ? and id = ?
                """, quantity, tenantId, orderLineId);
    }

    /** The receipts of an order, oldest first, each with its lines. */
    public List<ReceiptView> receipts(UUID tenantId, UUID orderId) {
        Map<UUID, List<ReceiptLineView>> lines = new LinkedHashMap<>();
        jdbc.query("""
                select r.id, r.receipt_id, r.order_line_id, p.sku, p.name, u.code as uom_code, u.decimal_places,
                       r.quantity, r.unit_cost, r.returned_quantity
                from procurement.goods_receipt_lines r
                join procurement.purchase_order_lines l on l.id = r.order_line_id and l.tenant_id = r.tenant_id
                join inventory.products p on p.id = l.product_id and p.tenant_id = l.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                where r.tenant_id = ? and r.order_id = ? order by l.line_no
                """, rs -> {
                    lines.computeIfAbsent(uuid(rs, "receipt_id"), k -> new ArrayList<>()).add(new ReceiptLineView(
                            uuid(rs, "id"), uuid(rs, "order_line_id"), rs.getString("sku"), rs.getString("name"),
                            rs.getString("uom_code"), rs.getInt("decimal_places"),
                            Decimals.atLeast(rs.getBigDecimal("quantity"), rs.getInt("decimal_places")),
                            Decimals.plain(rs.getBigDecimal("unit_cost")),
                            Decimals.atLeast(rs.getBigDecimal("returned_quantity"), rs.getInt("decimal_places")),
                            Decimals.atLeast(rs.getBigDecimal("quantity").subtract(rs.getBigDecimal("returned_quantity")),
                                    rs.getInt("decimal_places"))));
                }, tenantId, orderId);
        return jdbc.query("""
                select g.*, w.code as warehouse_code, w.name as warehouse_name, u.display_name
                from procurement.goods_receipts g
                join organization.warehouses w on w.id = g.warehouse_id and w.tenant_id = g.tenant_id
                join identity.users u on u.id = g.created_by
                where g.tenant_id = ? and g.order_id = ? order by g.created_at, g.number
                """, (rs, i) -> new ReceiptView(uuid(rs, "id"), rs.getString("number"), uuid(rs, "order_id"),
                uuid(rs, "warehouse_id"), rs.getString("warehouse_code"), rs.getString("warehouse_name"),
                instant(rs, "received_at"), rs.getString("delivery_note"), rs.getString("note"),
                instant(rs, "created_at"), rs.getString("display_name"),
                lines.getOrDefault(uuid(rs, "id"), List.of())), tenantId, orderId);
    }

    static OrderLineView view(Line l, String currency) {
        BigDecimal zero = BigDecimal.ZERO;
        BigDecimal receivable = l.maxReceivable() == null ? zero : l.maxReceivable().subtract(l.received()).max(zero);
        return new OrderLineView(l.id(), l.lineNo(), l.productId(), l.sku(), l.productName(), l.baseUomId(), l.uomCode(),
                l.decimalPlaces(), l.description(), Decimals.atLeast(l.quantity(), l.decimalPlaces()),
                Decimals.money(l.unitPrice(), currency), Decimals.plain(l.taxPercent()),
                Decimals.money(l.netAmount(), currency), Decimals.money(l.taxAmount(), currency),
                Decimals.atLeast(l.received(), l.decimalPlaces()),
                Decimals.atLeast(l.quantity().subtract(l.received()).max(zero), l.decimalPlaces()),
                Decimals.atLeast(receivable, l.decimalPlaces()));
    }
}
