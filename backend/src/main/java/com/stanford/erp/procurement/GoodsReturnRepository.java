package com.stanford.erp.procurement;

import com.stanford.erp.inventory.LotDtos.LotQuantity;
import com.stanford.erp.inventory.LotRepository;
import com.stanford.erp.platform.document.Decimals;
import com.stanford.erp.procurement.GoodsReturnDtos.ReturnLineView;
import com.stanford.erp.procurement.GoodsReturnDtos.ReturnView;
import com.stanford.erp.procurement.PurchaseOrderDtos.ReceiptLotView;
import java.math.BigDecimal;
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

/** Every query filters by tenant explicitly. RLS enforces it regardless. */
@Repository
public class GoodsReturnRepository {

    record Receipt(UUID id, String number, UUID warehouseId, Instant receivedAt) {}

    record ReceiptLine(UUID id, UUID orderLineId, UUID productId, BigDecimal quantity, BigDecimal returned,
                       BigDecimal unitCost) {}

    /** How much of one batch or serial number a receipt line brought in, and how much of it has gone back since. */
    record ReceiptLot(UUID receiptLineId, String code, LocalDate expiresOn, int decimalPlaces, BigDecimal received, BigDecimal returned) {

        ReceiptLotView view() {
            return new ReceiptLotView(code, expiresOn, Decimals.atLeast(received, decimalPlaces),
                    Decimals.atLeast(received.subtract(returned), decimalPlaces));
        }
    }

    record Existing(UUID id, UUID orderId, String requestHash) {}

    private final JdbcTemplate jdbc;
    private final LotRepository lots;

    public GoodsReturnRepository(JdbcTemplate jdbc, LotRepository lots) {
        this.jdbc = jdbc;
        this.lots = lots;
    }

    public Optional<Receipt> findReceipt(UUID tenantId, UUID orderId, UUID receiptId) {
        return jdbc.query("""
                select id, number, warehouse_id, received_at from procurement.goods_receipts
                where tenant_id = ? and order_id = ? and id = ?
                """, (rs, i) -> new Receipt(rs.getObject("id", UUID.class), rs.getString("number"),
                rs.getObject("warehouse_id", UUID.class), rs.getObject("received_at", OffsetDateTime.class).toInstant()),
                tenantId, orderId, receiptId).stream().findFirst();
    }

    /** Read under the order's lock, which every return takes, so returned is up to date. */
    public List<ReceiptLine> receiptLines(UUID tenantId, UUID receiptId) {
        return jdbc.query("""
                select r.id, r.order_line_id, l.product_id, r.quantity, r.returned_quantity, r.unit_cost
                from procurement.goods_receipt_lines r
                join procurement.purchase_order_lines l on l.id = r.order_line_id and l.tenant_id = r.tenant_id
                where r.tenant_id = ? and r.receipt_id = ?
                """, (rs, i) -> new ReceiptLine(rs.getObject("id", UUID.class), rs.getObject("order_line_id", UUID.class),
                rs.getObject("product_id", UUID.class), rs.getBigDecimal("quantity"),
                rs.getBigDecimal("returned_quantity"), rs.getBigDecimal("unit_cost")), tenantId, receiptId);
    }

    /** For every receipt line of an order. Under the order's lock, returned is up to date. */
    public List<ReceiptLot> receiptLots(UUID tenantId, UUID orderId) {
        return jdbc.query("""
                with back as (
                    select b.receipt_line_id, x.lot_id, -sum(x.quantity) as quantity
                    from procurement.goods_return_lines b
                    join procurement.goods_receipt_lines r on r.id = b.receipt_line_id and r.tenant_id = b.tenant_id
                    join inventory.stock_movements m on m.tenant_id = b.tenant_id and m.source_line_id = b.id
                         and m.source_type in ('RECEIPT_CORRECTION','SUPPLIER_RETURN')
                    join inventory.stock_movement_lots x on x.tenant_id = m.tenant_id and x.movement_id = m.id
                    where b.tenant_id = ? and r.order_id = ? group by b.receipt_line_id, x.lot_id)
                select r.id, t.code, t.expires_on, u.decimal_places, x.quantity, coalesce(back.quantity, 0) as returned
                from procurement.goods_receipt_lines r
                join inventory.stock_movements m on m.tenant_id = r.tenant_id and m.source_line_id = r.id and m.source_type = 'GOODS_RECEIPT'
                join inventory.stock_movement_lots x on x.tenant_id = m.tenant_id and x.movement_id = m.id
                join inventory.lots t on t.tenant_id = x.tenant_id and t.id = x.lot_id
                join inventory.products p on p.tenant_id = m.tenant_id and p.id = m.product_id
                join inventory.units_of_measure u on u.tenant_id = p.tenant_id and u.id = p.base_uom_id
                left join back on back.receipt_line_id = r.id and back.lot_id = x.lot_id
                where r.tenant_id = ? and r.order_id = ? order by t.expires_on nulls last, t.code
                """, (rs, i) -> new ReceiptLot(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getObject("expires_on", LocalDate.class), rs.getInt("decimal_places"), rs.getBigDecimal("quantity"),
                rs.getBigDecimal("returned")), tenantId, orderId, tenantId, orderId);
    }

    public Optional<Existing> findByKey(UUID tenantId, String key) {
        return jdbc.query("""
                select id, order_id, request_hash from procurement.goods_returns
                where tenant_id = ? and idempotency_key = ?
                """, (rs, i) -> new Existing(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class),
                rs.getString("request_hash")), tenantId, key).stream().findFirst();
    }

    public UUID insert(UUID tenantId, UUID companyId, UUID userId, String number, String kind, UUID orderId,
                       UUID receiptId, UUID warehouseId, boolean reopensOrder, Instant returnedAt, String reason,
                       String supplierReference, String idempotencyKey, String requestHash) {
        return jdbc.queryForObject("""
                insert into procurement.goods_returns
                  (tenant_id, company_id, number, kind, order_id, receipt_id, warehouse_id, reopens_order, returned_at,
                   reason, supplier_reference, idempotency_key, request_hash, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, number, kind, orderId, receiptId, warehouseId, reopensOrder,
                OffsetDateTime.ofInstant(returnedAt, ZoneOffset.UTC), reason, supplierReference, idempotencyKey,
                requestHash, userId);
    }

    /** Records the line and adds it to the receipt line's running total. */
    public UUID insertLine(UUID tenantId, UUID companyId, UUID returnId, UUID receiptId, ReceiptLine line,
                           BigDecimal quantity) {
        jdbc.update("""
                update procurement.goods_receipt_lines set returned_quantity = returned_quantity + ?
                where tenant_id = ? and id = ?
                """, quantity, tenantId, line.id());
        return jdbc.queryForObject("""
                insert into procurement.goods_return_lines
                  (tenant_id, company_id, return_id, receipt_id, receipt_line_id, order_line_id, quantity)
                values (?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, returnId, receiptId, line.id(), line.orderLineId(), quantity);
    }

    /** The corrections and returns of an order, oldest first, each with its lines. */
    public List<ReturnView> list(UUID tenantId, UUID orderId) {
        Map<UUID, List<LotQuantity>> moved = lots.ofDocumentLines(tenantId, List.of("RECEIPT_CORRECTION", "SUPPLIER_RETURN"),
                jdbc.queryForList("""
                        select b.id from procurement.goods_return_lines b
                        join procurement.purchase_order_lines l on l.id = b.order_line_id and l.tenant_id = b.tenant_id
                        where l.tenant_id = ? and l.order_id = ?
                        """, UUID.class, tenantId, orderId));
        Map<UUID, List<ReturnLineView>> lines = new HashMap<>();
        jdbc.query("""
                select b.id, b.return_id, b.receipt_line_id, p.sku, p.name, u.code as uom_code, u.decimal_places, b.quantity
                from procurement.goods_return_lines b
                join procurement.purchase_order_lines l on l.id = b.order_line_id and l.tenant_id = b.tenant_id
                join inventory.products p on p.id = l.product_id and p.tenant_id = l.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                where l.tenant_id = ? and l.order_id = ? order by l.line_no
                """, rs -> {
                    lines.computeIfAbsent(rs.getObject("return_id", UUID.class), k -> new ArrayList<>()).add(
                            new ReturnLineView(rs.getObject("id", UUID.class), rs.getObject("receipt_line_id", UUID.class),
                                    rs.getString("sku"), rs.getString("name"), rs.getString("uom_code"),
                                    Decimals.atLeast(rs.getBigDecimal("quantity"), rs.getInt("decimal_places")),
                                    moved.getOrDefault(rs.getObject("id", UUID.class), List.of())));
                }, tenantId, orderId);
        return jdbc.query("""
                select g.*, r.number as receipt_number, w.code as warehouse_code, u.display_name
                from procurement.goods_returns g
                join procurement.goods_receipts r on r.id = g.receipt_id and r.tenant_id = g.tenant_id
                join organization.warehouses w on w.id = g.warehouse_id and w.tenant_id = g.tenant_id
                join identity.users u on u.id = g.created_by
                where g.tenant_id = ? and g.order_id = ? order by g.created_at, g.number
                """, (rs, i) -> new ReturnView(rs.getObject("id", UUID.class), rs.getString("number"),
                rs.getString("kind"), rs.getObject("receipt_id", UUID.class), rs.getString("receipt_number"),
                rs.getString("warehouse_code"), rs.getBoolean("reopens_order"),
                rs.getObject("returned_at", OffsetDateTime.class).toInstant(), rs.getString("reason"),
                rs.getString("supplier_reference"), rs.getString("display_name"),
                lines.getOrDefault(rs.getObject("id", UUID.class), List.of())), tenantId, orderId);
    }
}
