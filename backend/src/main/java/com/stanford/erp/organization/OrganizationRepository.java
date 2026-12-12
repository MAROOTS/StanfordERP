package com.stanford.erp.organization;

import com.stanford.erp.organization.OrganizationDtos.CompanyRequest;
import com.stanford.erp.organization.OrganizationDtos.CompanyView;
import com.stanford.erp.organization.OrganizationDtos.UnitRequest;
import com.stanford.erp.organization.OrganizationDtos.UnitView;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Every query filters by tenant explicitly (belt and braces); RLS enforces it regardless. */
@Repository
public class OrganizationRepository {

    private static final String COMPANY_COLS =
            "id, code, name, legal_name, base_currency, country_code, timezone, status";

    private static final RowMapper<CompanyView> COMPANY = (rs, i) -> new CompanyView(
            rs.getObject("id", UUID.class),
            rs.getString("code"),
            rs.getString("name"),
            rs.getString("legal_name"),
            rs.getString("base_currency"),
            rs.getString("country_code"),
            rs.getString("timezone"),
            rs.getString("status"));

    private static final RowMapper<UnitView> UNIT = (rs, i) -> new UnitView(
            rs.getObject("id", UUID.class),
            rs.getObject("company_id", UUID.class),
            rs.getString("code"),
            rs.getString("name"),
            rs.getString("status"),
            rs.getObject("branch_id", UUID.class),
            rs.getString("address"));

    private final JdbcTemplate jdbc;

    public OrganizationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static String unitCols(UnitKind kind) {
        return "id, company_id, code, name, status, "
                + (kind.hasBranch() ? "branch_id" : "null::uuid as branch_id") + ", "
                + (kind.hasAddress() ? "address" : "null::text as address");
    }

    // ---- companies ----

    public List<CompanyView> listCompanies(UUID tenantId) {
        return jdbc.query("select " + COMPANY_COLS
                + " from organization.companies where tenant_id = ? order by code", COMPANY, tenantId);
    }

    public Optional<CompanyView> findCompany(UUID tenantId, UUID id) {
        return jdbc.query("select " + COMPANY_COLS
                        + " from organization.companies where tenant_id = ? and id = ?", COMPANY, tenantId, id)
                .stream().findFirst();
    }

    public CompanyView insertCompany(UUID tenantId, UUID userId, String code, CompanyRequest r, String timezone) {
        return jdbc.queryForObject("""
                insert into organization.companies
                  (tenant_id, code, name, legal_name, base_currency, country_code, timezone, created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning """ + " " + COMPANY_COLS, COMPANY,
                tenantId, code, r.name(), r.legalName(), r.baseCurrency(), r.countryCode(), timezone, userId, userId);
    }

    public Optional<CompanyView> updateCompany(UUID tenantId, UUID id, UUID userId,
                                               String name, String legalName, String timezone) {
        return jdbc.query("""
                update organization.companies
                set name = ?, legal_name = ?, timezone = ?, updated_by = ?, updated_at = now(), version = version + 1
                where tenant_id = ? and id = ?
                returning """ + " " + COMPANY_COLS, COMPANY,
                name, legalName, timezone, userId, tenantId, id).stream().findFirst();
    }

    // ---- branches / departments / cost centres / warehouses ----

    public List<UnitView> listUnits(UnitKind kind, UUID tenantId, UUID companyId) {
        return jdbc.query("select " + unitCols(kind) + " from organization." + kind.table()
                + " where tenant_id = ? and company_id = ? order by code", UNIT, tenantId, companyId);
    }

    private static final RowMapper<OrganizationDtos.WarehouseRef> WAREHOUSE_REF = (rs, i) -> new OrganizationDtos.WarehouseRef(
            rs.getObject("id", UUID.class), rs.getObject("company_id", UUID.class), rs.getString("code"),
            rs.getString("name"), rs.getString("status"));

    public Optional<OrganizationDtos.WarehouseRef> findWarehouse(UUID tenantId, UUID id) {
        return jdbc.query("select id, company_id, code, name, status from organization.warehouses "
                + "where tenant_id = ? and id = ?", WAREHOUSE_REF, tenantId, id).stream().findFirst();
    }

    public List<OrganizationDtos.WarehouseRef> listActiveWarehouses(UUID tenantId, UUID companyId) {
        return jdbc.query("select id, company_id, code, name, status from organization.warehouses "
                        + "where tenant_id = ? and company_id = ? and status = 'ACTIVE' order by code",
                WAREHOUSE_REF, tenantId, companyId);
    }

    public UnitView insertUnit(UnitKind kind, UUID tenantId, UUID companyId, UUID userId,
                               String code, UnitRequest r) {
        List<Object> args = new ArrayList<>(List.of(tenantId, companyId, code, r.name(), userId, userId));
        StringBuilder cols = new StringBuilder("tenant_id, company_id, code, name, created_by, updated_by");
        StringBuilder marks = new StringBuilder("?, ?, ?, ?, ?, ?");
        if (kind.hasBranch()) {
            cols.append(", branch_id");
            marks.append(", ?");
            args.add(r.branchId());
        }
        if (kind.hasAddress()) {
            cols.append(", address");
            marks.append(", ?");
            args.add(r.address());
        }
        String sql = "insert into organization." + kind.table() + " (" + cols + ") values (" + marks + ")"
                + " returning " + unitCols(kind);
        return jdbc.queryForObject(sql, UNIT, args.toArray());
    }
}