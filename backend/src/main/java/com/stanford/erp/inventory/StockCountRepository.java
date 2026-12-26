package com.stanford.erp.inventory;

import com.stanford.erp.inventory.StockCountDtos.CountSummary;
import com.stanford.erp.inventory.StockCountDtos.LineView;
import com.stanford.erp.inventory.StockCountDtos.SettingsView;
import com.stanford.erp.platform.document.Decimals;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Stock counts and their lines. Every query filters by tenant explicitly; RLS enforces it regardless. */
@Repository
public class StockCountRepository {

    record Existing(UUID id, String requestHash) {}

    record Header(UUID id, String number, String status, UUID warehouseId, String warehouseCode, String warehouseName,
                  String categoryName, String reason, Instant createdAt, String createdBy, UUID submittedById,
                  String submittedBy, Instant submittedAt, String approvedBy, Instant approvedAt, boolean selfApproved,
                  String sentBackReason, String endReason, long version) {}

    record Totals(int lines, int counted, int different, int problems, BigDecimal value) {}

    record Line(UUID id, String sku, int decimalPlaces, BigDecimal counted, BigDecimal expected, UUID countedById, String note,
                long version) {}

    record Difference(UUID lineId, UUID productId, BigDecimal difference, long valueEntryNo, Instant countedAt, String note) {}

    /**
     * Every line with what it would do to the stock if the count were posted now. The posting itself decides again under
     * lock; this tells people beforehand which lines will be refused.
     */
    private static final String LINES = """
            with x as (
                select l.id, l.version, l.product_id, p.sku, p.name as product_name, u.code as uom_code, u.decimal_places,
                       l.counted, l.expected, l.counted - l.expected as difference, l.note, l.counted_at,
                       usr.display_name as counted_by, coalesce(b.on_hand, 0) as on_hand,
                       coalesce(e.value, round((l.counted - l.expected) * v.unit_cost, ?)) as value,
                       case when c.status not in ('COUNTING','SUBMITTED') or l.counted is null or l.counted = l.expected then null
                            when exists (select 1 from inventory.stock_value_entries later
                                           join inventory.stock_movements a on a.id = later.movement_id and a.tenant_id = later.tenant_id
                                          where later.tenant_id = l.tenant_id and later.company_id = l.company_id
                                            and later.product_id = l.product_id and later.entry_no > l.value_entry_no
                                            and a.warehouse_id = c.warehouse_id and a.movement_type = 'ADJUSTMENT') then 'RECOUNT'
                            when coalesce(b.on_hand, 0) + l.counted - l.expected < 0 then 'SHORT'
                            when coalesce(b.on_hand, 0) + l.counted - l.expected < coalesce(b.reserved, 0) then 'RESERVED'
                            when l.counted > l.expected and v.unit_cost is null then 'COST'
                       end as problem
                from inventory.stock_count_lines l
                join inventory.stock_counts c on c.id = l.count_id and c.tenant_id = l.tenant_id
                join inventory.products p on p.id = l.product_id and p.tenant_id = l.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                left join inventory.stock_balances b on b.tenant_id = l.tenant_id and b.company_id = l.company_id
                     and b.product_id = l.product_id and b.warehouse_id = c.warehouse_id
                left join inventory.stock_values v on v.tenant_id = l.tenant_id and v.company_id = l.company_id
                     and v.product_id = l.product_id
                left join inventory.stock_movements m on m.tenant_id = l.tenant_id and m.source_type = 'STOCK_COUNT'
                     and m.source_line_id = l.id
                left join inventory.stock_value_entries e on e.movement_id = m.id and e.tenant_id = m.tenant_id
                left join identity.users usr on usr.id = l.counted_by
                where l.tenant_id = ? and l.count_id = ?)
            """;

    private final JdbcTemplate jdbc;

    public StockCountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------- settings ----------------

    /** No row means the defaults, at version 0. */
    SettingsView settings(UUID tenantId, UUID companyId) {
        return jdbc.query("select allow_self_count_approval, version from inventory.settings where tenant_id = ? and company_id = ?",
                (rs, i) -> new SettingsView(rs.getBoolean(1), rs.getLong(2)), tenantId, companyId)
                .stream().findFirst().orElse(new SettingsView(false, 0));
    }

    /** @return rows changed: 0 means the version moved on */
    int saveSettings(UUID tenantId, UUID companyId, UUID userId, boolean allowSelfApproval, long version) {
        if (version == 0) {
            return jdbc.update("""
                    insert into inventory.settings (tenant_id, company_id, allow_self_count_approval, updated_by)
                    values (?, ?, ?, ?) on conflict do nothing
                    """, tenantId, companyId, allowSelfApproval, userId);
        }
        return jdbc.update("""
                update inventory.settings
                   set allow_self_count_approval = ?, updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and company_id = ? and version = ?
                """, allowSelfApproval, userId, tenantId, companyId, version);
    }

    // ---------------- counts ----------------

    List<CountSummary> list(UUID tenantId, UUID companyId, UUID warehouseId, String status, int limit, long offset) {
        StringBuilder sql = new StringBuilder("""
                select c.id, c.number, w.code, w.name, c.reason, c.status, t.lines, t.counted, c.created_at, u.display_name
                from inventory.stock_counts c
                join organization.warehouses w on w.id = c.warehouse_id and w.tenant_id = c.tenant_id
                join identity.users u on u.id = c.created_by
                cross join lateral (select count(*) as lines, count(l.counted) as counted from inventory.stock_count_lines l
                                     where l.tenant_id = c.tenant_id and l.count_id = c.id) t
                where c.tenant_id = ? and c.company_id = ?
                """);
        List<Object> args = new ArrayList<>(List.of(tenantId, companyId));
        if (warehouseId != null) {
            sql.append(" and c.warehouse_id = ?");
            args.add(warehouseId);
        }
        if (status != null) {
            sql.append(" and c.status = ?");
            args.add(status);
        }
        sql.append(" order by c.created_at desc, c.id desc limit ? offset ?");
        args.addAll(List.of(limit, offset));
        return jdbc.query(sql.toString(), (rs, i) -> new CountSummary(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7), rs.getInt(8),
                instant(rs, "created_at"), rs.getString(10)), args.toArray());
    }

    Optional<Existing> findByKey(UUID tenantId, String key) {
        return jdbc.query("select id, request_hash from inventory.stock_counts where tenant_id = ? and idempotency_key = ?",
                (rs, i) -> new Existing(rs.getObject(1, UUID.class), rs.getString(2)), tenantId, key).stream().findFirst();
    }

    boolean hasOpenCount(UUID tenantId, UUID companyId, UUID warehouseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from inventory.stock_counts where tenant_id = ? and company_id = ? and warehouse_id = ?
                                  and status in ('COUNTING','SUBMITTED'))
                """, Boolean.class, tenantId, companyId, warehouseId));
    }

    UUID insert(UUID tenantId, UUID companyId, UUID userId, String number, UUID warehouseId, UUID categoryId, String reason,
                String key, String hash) {
        return jdbc.queryForObject("""
                insert into inventory.stock_counts (tenant_id, company_id, number, warehouse_id, category_id, reason,
                                                    idempotency_key, request_hash, created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id
                """, UUID.class, tenantId, companyId, number, warehouseId, categoryId, reason, key, hash, userId, userId);
    }

    /** One line for each product the warehouse holds. At most limit lines are written, so a count over it can be refused. */
    int fillSheet(UUID tenantId, UUID companyId, UUID countId, UUID warehouseId, UUID categoryId, int limit) {
        return jdbc.update("""
                insert into inventory.stock_count_lines (tenant_id, company_id, count_id, product_id)
                select b.tenant_id, b.company_id, ?, b.product_id from inventory.stock_balances b
                  join inventory.products p on p.id = b.product_id and p.tenant_id = b.tenant_id
                 where b.tenant_id = ? and b.company_id = ? and b.warehouse_id = ? and b.on_hand > 0
                   and (?::uuid is null or p.category_id = ?::uuid)
                 limit ?
                """, countId, tenantId, companyId, warehouseId, categoryId, categoryId, limit);
    }

    /** exclusive: to move the count on. Otherwise only to keep it where it is, which several people can do at once. */
    boolean lock(UUID tenantId, UUID companyId, UUID id, boolean exclusive) {
        return !jdbc.queryForList("select id from inventory.stock_counts where tenant_id = ? and company_id = ? and id = ? for "
                + (exclusive ? "update" : "share"), UUID.class, tenantId, companyId, id).isEmpty();
    }

    Optional<Header> find(UUID tenantId, UUID companyId, UUID id) {
        return jdbc.query("""
                select c.id, c.number, c.status, c.warehouse_id, w.code, w.name, k.name as category_name, c.reason, c.created_at,
                       cr.display_name as created_by, c.submitted_by as submitted_by_id, su.display_name as submitted_by,
                       c.submitted_at, ap.display_name as approved_by, c.approved_at, c.self_approved, c.sent_back_reason,
                       c.end_reason, c.version
                from inventory.stock_counts c
                join organization.warehouses w on w.id = c.warehouse_id and w.tenant_id = c.tenant_id
                left join inventory.product_categories k on k.id = c.category_id and k.tenant_id = c.tenant_id
                join identity.users cr on cr.id = c.created_by
                left join identity.users su on su.id = c.submitted_by
                left join identity.users ap on ap.id = c.approved_by
                where c.tenant_id = ? and c.company_id = ? and c.id = ?
                """, (rs, i) -> new Header(rs.getObject("id", UUID.class), rs.getString("number"), rs.getString("status"),
                rs.getObject("warehouse_id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("category_name"), rs.getString("reason"), instant(rs, "created_at"), rs.getString("created_by"),
                rs.getObject("submitted_by_id", UUID.class), rs.getString("submitted_by"), instant(rs, "submitted_at"),
                rs.getString("approved_by"), instant(rs, "approved_at"), rs.getBoolean("self_approved"),
                rs.getString("sent_back_reason"), rs.getString("end_reason"), rs.getLong("version")),
                tenantId, companyId, id).stream().findFirst();
    }

    boolean countedAny(UUID tenantId, UUID countId, UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from inventory.stock_count_lines where tenant_id = ? and count_id = ? and counted_by = ?)",
                Boolean.class, tenantId, countId, userId));
    }

    void submit(UUID tenantId, UUID id, UUID userId) {
        jdbc.update("""
                update inventory.stock_counts set status = 'SUBMITTED', submitted_by = ?, submitted_at = now(),
                       updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and id = ?
                """, userId, userId, tenantId, id);
    }

    void sendBack(UUID tenantId, UUID id, UUID userId, String reason) {
        jdbc.update("""
                update inventory.stock_counts set status = 'COUNTING', submitted_by = null, submitted_at = null, sent_back_reason = ?,
                       updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and id = ?
                """, reason, userId, tenantId, id);
    }

    void cancel(UUID tenantId, UUID id, UUID userId, String reason) {
        jdbc.update("""
                update inventory.stock_counts set status = 'CANCELLED', end_reason = ?, updated_by = ?, updated_at = now(),
                       version = version + 1
                 where tenant_id = ? and id = ?
                """, reason, userId, tenantId, id);
    }

    void approve(UUID tenantId, UUID id, UUID userId, boolean self) {
        jdbc.update("""
                update inventory.stock_counts set status = 'POSTED', approved_by = ?, approved_at = now(), self_approved = ?,
                       updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and id = ?
                """, userId, self, userId, tenantId, id);
    }

    // ---------------- lines ----------------

    Totals totals(UUID tenantId, UUID countId, int currencyDecimals) {
        return jdbc.queryForObject(LINES + """
                select count(*), count(counted), count(*) filter (where difference <> 0), count(problem), coalesce(sum(value), 0) from x
                """, (rs, i) -> new Totals(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getBigDecimal(5)),
                currencyDecimals, tenantId, countId);
    }

    /** show: ALL, UNCOUNTED, DIFFERENT or PROBLEM. currency is null for people who may not see costs. */
    List<LineView> lines(UUID tenantId, UUID countId, int currencyDecimals, String currency, String show, String q, int limit,
                         long offset) {
        StringBuilder sql = new StringBuilder(LINES).append("select * from x where ").append(switch (show) {
            case "UNCOUNTED" -> "counted is null";
            case "DIFFERENT" -> "difference <> 0";
            case "PROBLEM" -> "problem is not null";
            default -> "true";
        });
        List<Object> args = new ArrayList<>(List.of(currencyDecimals, tenantId, countId));
        if (q != null && !q.isBlank()) {
            String like = "%" + StockRepository.escapeLike(q.trim()) + "%";
            sql.append(" and (sku ilike ? escape '\\' or product_name ilike ? escape '\\')");
            args.addAll(List.of(like, like));
        }
        sql.append(" order by sku limit ? offset ?");
        args.addAll(List.of(limit, offset));
        return jdbc.query(sql.toString(), (rs, i) -> line(rs, currency), args.toArray());
    }

    LineView lineView(UUID tenantId, UUID countId, UUID lineId, int currencyDecimals, String currency) {
        return jdbc.queryForObject(LINES + "select * from x where id = ?", (rs, i) -> line(rs, currency),
                currencyDecimals, tenantId, countId, lineId);
    }

    private static LineView line(ResultSet rs, String currency) throws SQLException {
        int decimals = rs.getInt("decimal_places");
        boolean counted = rs.getBigDecimal("counted") != null;
        BigDecimal value = rs.getBigDecimal("value");
        return new LineView(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class), rs.getString("sku"),
                rs.getString("product_name"), rs.getString("uom_code"), decimals, quantity(rs, "counted", decimals),
                quantity(rs, "expected", decimals), quantity(rs, "difference", decimals),
                counted ? quantity(rs, "on_hand", decimals) : null,
                currency == null || value == null ? null : Decimals.money(value, currency), rs.getString("problem"),
                rs.getString("note"), rs.getString("counted_by"), instant(rs, "counted_at"), rs.getLong("version"));
    }

    private static String quantity(ResultSet rs, String column, int decimals) throws SQLException {
        BigDecimal value = rs.getBigDecimal(column);
        return value == null ? null : Decimals.atLeast(value, decimals);
    }

    /** @return the new line, or nothing when the product is already on the sheet */
    Optional<UUID> addLine(UUID tenantId, UUID companyId, UUID countId, UUID productId) {
        return jdbc.queryForList("""
                insert into inventory.stock_count_lines (tenant_id, company_id, count_id, product_id) values (?, ?, ?, ?)
                on conflict (tenant_id, count_id, product_id) do nothing returning id
                """, UUID.class, tenantId, companyId, countId, productId).stream().findFirst();
    }

    UUID lineOf(UUID tenantId, UUID countId, UUID productId) {
        return jdbc.queryForObject("select id from inventory.stock_count_lines where tenant_id = ? and count_id = ? and product_id = ?",
                UUID.class, tenantId, countId, productId);
    }

    Optional<Line> lockLine(UUID tenantId, UUID countId, UUID lineId) {
        return jdbc.query("""
                select l.id, p.sku, u.decimal_places, l.counted, l.expected, l.counted_by, l.note, l.version
                from inventory.stock_count_lines l
                join inventory.products p on p.id = l.product_id and p.tenant_id = l.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                where l.tenant_id = ? and l.count_id = ? and l.id = ? for update of l
                """, (rs, i) -> new Line(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getBigDecimal(4),
                rs.getBigDecimal(5), rs.getObject(6, UUID.class), rs.getString(7), rs.getLong(8)),
                tenantId, countId, lineId).stream().findFirst();
    }

    /** What the system says, and how far its history went, are read by the same statement, so they belong together. */
    void recordCounted(UUID tenantId, UUID lineId, UUID warehouseId, UUID userId, BigDecimal counted, String note) {
        jdbc.update("""
                update inventory.stock_count_lines l
                   set counted = ?, note = ?, counted_by = ?, counted_at = now(), version = version + 1,
                       expected = coalesce((select b.on_hand from inventory.stock_balances b
                                             where b.tenant_id = l.tenant_id and b.company_id = l.company_id
                                               and b.product_id = l.product_id and b.warehouse_id = ?), 0),
                       value_entry_no = coalesce((select v.last_entry_no from inventory.stock_values v
                                                   where v.tenant_id = l.tenant_id and v.company_id = l.company_id
                                                     and v.product_id = l.product_id), 0)
                 where l.tenant_id = ? and l.id = ?
                """, counted, note, userId, warehouseId, tenantId, lineId);
    }

    void setNote(UUID tenantId, UUID lineId, String note) {
        jdbc.update("update inventory.stock_count_lines set note = ?, version = version + 1 where tenant_id = ? and id = ?",
                note, tenantId, lineId);
    }

    void clearCounted(UUID tenantId, UUID lineId, String note) {
        jdbc.update("""
                update inventory.stock_count_lines
                   set counted = null, expected = null, value_entry_no = null, counted_by = null, counted_at = null, note = ?,
                       version = version + 1
                 where tenant_id = ? and id = ?
                """, note, tenantId, lineId);
    }

    List<Difference> differences(UUID tenantId, UUID countId) {
        return jdbc.query("""
                select id, product_id, counted - expected, value_entry_no, counted_at, note from inventory.stock_count_lines
                where tenant_id = ? and count_id = ? and counted <> expected
                """, (rs, i) -> new Difference(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getBigDecimal(3),
                rs.getLong(4), instant(rs, "counted_at"), rs.getString(6)), tenantId, countId);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
