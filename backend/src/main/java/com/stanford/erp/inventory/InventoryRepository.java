package com.stanford.erp.inventory;

import com.stanford.erp.inventory.InventoryDtos.CategoryView;
import com.stanford.erp.inventory.InventoryDtos.ProductView;
import com.stanford.erp.inventory.InventoryDtos.UomView;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Every query filters by tenant explicitly (belt and braces); RLS enforces it regardless. */
@Repository
public class InventoryRepository {

    private static final String UOM_COLS = "id, code, name, decimal_places, status, version";

    private static final RowMapper<UomView> UOM = (rs, i) -> new UomView(
            rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
            rs.getInt("decimal_places"), rs.getString("status"), rs.getLong("version"));

    private static final RowMapper<CategoryView> CATEGORY = (rs, i) -> new CategoryView(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("status"));

    private static final String PRODUCT_SELECT = """
            select p.id, p.company_id, p.sku, p.name, p.description, p.category_id, c.name as category_name,
                   p.base_uom_id, u.code as uom_code, p.kind, p.tracking, p.status, p.version
            from inventory.products p
            left join inventory.product_categories c on c.id = p.category_id and c.tenant_id = p.tenant_id
            join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
            """;

    private static final RowMapper<ProductView> PRODUCT = (rs, i) -> new ProductView(
            rs.getObject("id", UUID.class), rs.getObject("company_id", UUID.class), rs.getString("sku"),
            rs.getString("name"), rs.getString("description"), rs.getObject("category_id", UUID.class),
            rs.getString("category_name"), rs.getObject("base_uom_id", UUID.class), rs.getString("uom_code"),
            rs.getString("kind"), rs.getString("tracking"), rs.getString("status"), rs.getLong("version"));

    private final JdbcTemplate jdbc;

    public InventoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------- units of measure ----------------

    public List<UomView> listUnits(UUID tenantId) {
        return jdbc.query("select " + UOM_COLS + " from inventory.units_of_measure where tenant_id = ? order by code",
                UOM, tenantId);
    }

    public Optional<UomView> findUnit(UUID tenantId, UUID id) {
        return jdbc.query("select " + UOM_COLS + " from inventory.units_of_measure where tenant_id = ? and id = ?",
                UOM, tenantId, id).stream().findFirst();
    }

    public UomView insertUnit(UUID tenantId, UUID userId, String code, String name, int decimalPlaces) {
        return jdbc.queryForObject("insert into inventory.units_of_measure "
                + "(tenant_id, code, name, decimal_places, created_by, updated_by) values (?, ?, ?, ?, ?, ?) "
                + "returning " + UOM_COLS, UOM, tenantId, code, name, decimalPlaces, userId, userId);
    }

    /** @return the row only if its version still matches (otherwise someone else changed it first) */
    public Optional<UomView> updateUnit(UUID tenantId, UUID id, UUID userId, String name, String status, long version) {
        return jdbc.query("update inventory.units_of_measure set name = ?, status = ?, updated_by = ?, "
                + "updated_at = now(), version = version + 1 where tenant_id = ? and id = ? and version = ? "
                + "returning " + UOM_COLS, UOM, name, status, userId, tenantId, id, version).stream().findFirst();
    }

    /** @return 1 if created, 0 if the code already existed */
    public int insertUnitIfAbsent(UUID tenantId, UUID userId, String code, String name, int decimalPlaces) {
        return jdbc.update("insert into inventory.units_of_measure "
                + "(tenant_id, code, name, decimal_places, created_by, updated_by) values (?, ?, ?, ?, ?, ?) "
                + "on conflict (tenant_id, code) do nothing", tenantId, code, name, decimalPlaces, userId, userId);
    }

    // ---------------- categories ----------------

    public List<CategoryView> listCategories(UUID tenantId, UUID companyId) {
        return jdbc.query("select id, name, status from inventory.product_categories "
                + "where tenant_id = ? and company_id = ? order by lower(name)", CATEGORY, tenantId, companyId);
    }

    public CategoryView insertCategory(UUID tenantId, UUID companyId, UUID userId, String name) {
        return jdbc.queryForObject("insert into inventory.product_categories "
                + "(tenant_id, company_id, name, created_by, updated_by) values (?, ?, ?, ?, ?) "
                + "returning id, name, status", CATEGORY, tenantId, companyId, name, userId, userId);
    }

    // ---------------- products ----------------

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public List<ProductView> listProducts(UUID tenantId, UUID companyId, String q, String status, UUID categoryId,
                                          int limit, long offset) {
        StringBuilder sql = new StringBuilder(PRODUCT_SELECT).append(" where p.tenant_id = ? and p.company_id = ?");
        List<Object> args = new ArrayList<>(List.of(tenantId, companyId));
        if (!"ALL".equals(status)) {
            sql.append(" and p.status = ?");
            args.add(status);
        }
        if (categoryId != null) {
            sql.append(" and p.category_id = ?");
            args.add(categoryId);
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + escapeLike(q.trim()) + "%";
            sql.append(" and (p.sku ilike ? escape '\\' or p.name ilike ? escape '\\')");
            args.add(like);
            args.add(like);
        }
        sql.append(" order by p.sku limit ? offset ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), PRODUCT, args.toArray());
    }

    public Optional<ProductView> findProduct(UUID tenantId, UUID companyId, UUID id) {
        return jdbc.query(PRODUCT_SELECT + " where p.tenant_id = ? and p.company_id = ? and p.id = ?",
                PRODUCT, tenantId, companyId, id).stream().findFirst();
    }

    public UUID insertProduct(UUID tenantId, UUID companyId, UUID userId, String sku, String name, String description,
                              UUID categoryId, UUID baseUomId, String kind, String tracking) {
        return jdbc.queryForObject("insert into inventory.products (tenant_id, company_id, sku, name, description, "
                        + "category_id, base_uom_id, kind, tracking, created_by, updated_by) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id", UUID.class,
                tenantId, companyId, sku, name, description, categoryId, baseUomId, kind, tracking, userId, userId);
    }

    /** @return rows changed: 0 means the record is missing or its version moved on */
    public int updateProduct(UUID tenantId, UUID companyId, UUID id, UUID userId, String name, String description,
                             UUID categoryId, String status, long version) {
        return jdbc.update("update inventory.products set name = ?, description = ?, category_id = ?, status = ?, "
                        + "updated_by = ?, updated_at = now(), version = version + 1 "
                        + "where tenant_id = ? and company_id = ? and id = ? and version = ?",
                name, description, categoryId, status, userId, tenantId, companyId, id, version);
    }
}