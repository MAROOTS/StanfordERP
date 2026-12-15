package com.stanford.erp.procurement;

import com.stanford.erp.procurement.SupplierDtos.SupplierView;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Every query filters by tenant explicitly. RLS enforces it regardless. */
@Repository
public class SupplierRepository {

    private static final String SELECT = """
            select id, company_id, code, name, email, phone, tax_pin, address,
                   payment_terms_days, currency, status, version
            from procurement.suppliers
            """;

    private static final RowMapper<SupplierView> SUPPLIER = (rs, i) -> new SupplierView(
            rs.getObject("id", UUID.class), rs.getObject("company_id", UUID.class), rs.getString("code"),
            rs.getString("name"), rs.getString("email"), rs.getString("phone"), rs.getString("tax_pin"),
            rs.getString("address"), rs.getInt("payment_terms_days"), rs.getString("currency"),
            rs.getString("status"), rs.getLong("version"));

    private final JdbcTemplate jdbc;

    public SupplierRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public List<SupplierView> list(UUID tenantId, UUID companyId, String q, String status, int limit, long offset) {
        StringBuilder sql = new StringBuilder(SELECT).append(" where tenant_id = ? and company_id = ?");
        List<Object> args = new ArrayList<>(List.of(tenantId, companyId));
        if (!"ALL".equals(status)) {
            sql.append(" and status = ?");
            args.add(status);
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + escapeLike(q.trim()) + "%";
            sql.append(" and (code ilike ? escape '\\' or name ilike ? escape '\\' or tax_pin ilike ? escape '\\')");
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" order by code limit ? offset ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), SUPPLIER, args.toArray());
    }

    public Optional<SupplierView> find(UUID tenantId, UUID companyId, UUID id) {
        return jdbc.query(SELECT + " where tenant_id = ? and company_id = ? and id = ?",
                SUPPLIER, tenantId, companyId, id).stream().findFirst();
    }

    public UUID insert(UUID tenantId, UUID companyId, UUID userId, String code, String name, String email,
                       String phone, String taxPin, String address, int paymentTermsDays, String currency) {
        return jdbc.queryForObject("""
                insert into procurement.suppliers
                  (tenant_id, company_id, code, name, email, phone, tax_pin, address,
                   payment_terms_days, currency, created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, code, name, email, phone, taxPin, address,
                paymentTermsDays, currency, userId, userId);
    }

    /** @return rows changed: 0 means the record is missing or its version moved on */
    public int update(UUID tenantId, UUID companyId, UUID id, UUID userId, String name, String email, String phone,
                      String taxPin, String address, int paymentTermsDays, String currency, String status, long version) {
        return jdbc.update("""
                update procurement.suppliers
                   set name = ?, email = ?, phone = ?, tax_pin = ?, address = ?,
                       payment_terms_days = ?, currency = ?, status = ?,
                       updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and company_id = ? and id = ? and version = ?
                """, name, email, phone, taxPin, address, paymentTermsDays, currency, status, userId,
                tenantId, companyId, id, version);
    }
}