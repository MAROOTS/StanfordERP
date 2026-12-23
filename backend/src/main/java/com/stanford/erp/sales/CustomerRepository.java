package com.stanford.erp.sales;

import com.stanford.erp.platform.document.Decimals;
import com.stanford.erp.sales.CustomerDtos.CustomerView;
import com.stanford.erp.sales.CustomerDtos.PriceListView;
import com.stanford.erp.sales.CustomerDtos.PriceView;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Every query filters by tenant explicitly. RLS enforces it regardless. */
@Repository
public class CustomerRepository {

    /** The editable part of a customer, already checked. */
    record Details(String name, String email, String phone, String taxPin, String billingAddress, String deliveryAddress,
                   int paymentTermsDays, String currency, UUID priceListId) {}

    private static final String CUSTOMER_SELECT = """
            select c.*, p.code as price_list_code from sales.customers c
            left join sales.price_lists p on p.id = c.price_list_id and p.tenant_id = c.tenant_id
            """;

    private static final RowMapper<CustomerView> CUSTOMER = (rs, i) -> new CustomerView(
            rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), rs.getString("email"),
            rs.getString("phone"), rs.getString("tax_pin"), rs.getString("billing_address"),
            rs.getString("delivery_address"), rs.getInt("payment_terms_days"), rs.getString("currency"),
            rs.getObject("price_list_id", UUID.class), rs.getString("price_list_code"), rs.getString("status"),
            rs.getLong("version"));

    private static final RowMapper<PriceListView> PRICE_LIST = (rs, i) -> new PriceListView(
            rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), rs.getString("currency"),
            rs.getString("status"), rs.getLong("version"));

    private final JdbcTemplate jdbc;

    public CustomerRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    static String like(String q) {
        return "%" + q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    // ---------------- customers ----------------

    public List<CustomerView> list(UUID tenantId, UUID companyId, String q, String status, int limit, long offset) {
        StringBuilder sql = new StringBuilder(CUSTOMER_SELECT).append(" where c.tenant_id = ? and c.company_id = ?");
        List<Object> args = new ArrayList<>(List.of(tenantId, companyId));
        if (!"ALL".equals(status)) {
            sql.append(" and c.status = ?");
            args.add(status);
        }
        if (q != null && !q.isBlank()) {
            sql.append(" and (c.code ilike ? escape '\\' or c.name ilike ? escape '\\' or c.tax_pin ilike ? escape '\\')");
            args.addAll(List.of(like(q), like(q), like(q)));
        }
        sql.append(" order by c.code limit ? offset ?");
        args.addAll(List.of(limit, offset));
        return jdbc.query(sql.toString(), CUSTOMER, args.toArray());
    }

    public Optional<CustomerView> find(UUID tenantId, UUID companyId, UUID id) {
        return jdbc.query(CUSTOMER_SELECT + " where c.tenant_id = ? and c.company_id = ? and c.id = ?", CUSTOMER,
                tenantId, companyId, id).stream().findFirst();
    }

    public UUID insert(UUID tenantId, UUID companyId, UUID userId, String code, Details d) {
        return jdbc.queryForObject("""
                insert into sales.customers
                  (tenant_id, company_id, code, name, email, phone, tax_pin, billing_address, delivery_address,
                   payment_terms_days, currency, price_list_id, created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, tenantId, companyId, code, d.name(), d.email(), d.phone(), d.taxPin(), d.billingAddress(),
                d.deliveryAddress(), d.paymentTermsDays(), d.currency(), d.priceListId(), userId, userId);
    }

    /** @return rows changed: 0 means the record is missing or its version moved on */
    public int update(UUID tenantId, UUID companyId, UUID id, UUID userId, Details d, String status, long version) {
        return jdbc.update("""
                update sales.customers
                   set name = ?, email = ?, phone = ?, tax_pin = ?, billing_address = ?, delivery_address = ?,
                       payment_terms_days = ?, currency = ?, price_list_id = ?, status = ?,
                       updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and company_id = ? and id = ? and version = ?
                """, d.name(), d.email(), d.phone(), d.taxPin(), d.billingAddress(), d.deliveryAddress(),
                d.paymentTermsDays(), d.currency(), d.priceListId(), status, userId, tenantId, companyId, id, version);
    }

    // ---------------- price lists ----------------

    public List<PriceListView> priceLists(UUID tenantId, UUID companyId) {
        return jdbc.query("select * from sales.price_lists where tenant_id = ? and company_id = ? order by status, code",
                PRICE_LIST, tenantId, companyId);
    }

    public Optional<PriceListView> findPriceList(UUID tenantId, UUID companyId, UUID id) {
        return jdbc.query("select * from sales.price_lists where tenant_id = ? and company_id = ? and id = ?", PRICE_LIST,
                tenantId, companyId, id).stream().findFirst();
    }

    public UUID insertPriceList(UUID tenantId, UUID companyId, UUID userId, String code, String name, String currency) {
        return jdbc.queryForObject("""
                insert into sales.price_lists (tenant_id, company_id, code, name, currency, created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, ?) returning id
                """, UUID.class, tenantId, companyId, code, name, currency, userId, userId);
    }

    public int updatePriceList(UUID tenantId, UUID companyId, UUID id, UUID userId, String name, String status, long version) {
        return jdbc.update("""
                update sales.price_lists
                   set name = ?, status = ?, updated_by = ?, updated_at = now(), version = version + 1
                 where tenant_id = ? and company_id = ? and id = ? and version = ?
                """, name, status, userId, tenantId, companyId, id, version);
    }

    public List<PriceView> prices(UUID tenantId, UUID priceListId, String currency, String q, int limit, long offset) {
        StringBuilder sql = new StringBuilder("""
                select i.product_id, p.sku, p.name, u.code as uom_code, i.unit_price
                from sales.price_list_items i
                join inventory.products p on p.id = i.product_id and p.tenant_id = i.tenant_id
                join inventory.units_of_measure u on u.id = p.base_uom_id and u.tenant_id = p.tenant_id
                where i.tenant_id = ? and i.price_list_id = ?
                """);
        List<Object> args = new ArrayList<>(List.of(tenantId, priceListId));
        if (q != null && !q.isBlank()) {
            sql.append(" and (p.sku ilike ? escape '\\' or p.name ilike ? escape '\\')");
            args.addAll(List.of(like(q), like(q)));
        }
        sql.append(" order by p.sku limit ? offset ?");
        args.addAll(List.of(limit, offset));
        return jdbc.query(sql.toString(), (rs, i) -> new PriceView(rs.getObject("product_id", UUID.class),
                rs.getString("sku"), rs.getString("name"), rs.getString("uom_code"),
                Decimals.money(rs.getBigDecimal("unit_price"), currency)), args.toArray());
    }

    public Optional<BigDecimal> price(UUID tenantId, UUID priceListId, UUID productId) {
        return jdbc.queryForList("""
                select unit_price from sales.price_list_items where tenant_id = ? and price_list_id = ? and product_id = ?
                """, BigDecimal.class, tenantId, priceListId, productId).stream().findFirst();
    }

    public void setPrice(UUID tenantId, UUID companyId, UUID priceListId, UUID productId, UUID userId, BigDecimal price) {
        jdbc.update("""
                insert into sales.price_list_items (tenant_id, company_id, price_list_id, product_id, unit_price, updated_by)
                values (?, ?, ?, ?, ?, ?)
                on conflict (tenant_id, price_list_id, product_id)
                do update set unit_price = excluded.unit_price, updated_by = excluded.updated_by, updated_at = now()
                """, tenantId, companyId, priceListId, productId, price, userId);
    }

    public void removePrice(UUID tenantId, UUID priceListId, UUID productId) {
        jdbc.update("delete from sales.price_list_items where tenant_id = ? and price_list_id = ? and product_id = ?",
                tenantId, priceListId, productId);
    }
}
