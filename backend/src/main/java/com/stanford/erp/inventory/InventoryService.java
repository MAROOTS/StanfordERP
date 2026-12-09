package com.stanford.erp.inventory;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.inventory.InventoryDtos.CategoryRequest;
import com.stanford.erp.inventory.InventoryDtos.CategoryView;
import com.stanford.erp.inventory.InventoryDtos.DefaultsResult;
import com.stanford.erp.inventory.InventoryDtos.ProductCreateRequest;
import com.stanford.erp.inventory.InventoryDtos.ProductPage;
import com.stanford.erp.inventory.InventoryDtos.ProductUpdateRequest;
import com.stanford.erp.inventory.InventoryDtos.ProductView;
import com.stanford.erp.inventory.InventoryDtos.UomCreateRequest;
import com.stanford.erp.inventory.InventoryDtos.UomUpdateRequest;
import com.stanford.erp.inventory.InventoryDtos.UomView;
import com.stanford.erp.organization.OrganizationService;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {

    private record DefaultUnit(String code, String name, int decimals) {}

    private static final List<DefaultUnit> DEFAULT_UNITS = List.of(
            new DefaultUnit("PCS", "Piece", 0), new DefaultUnit("BOX", "Box", 0),
            new DefaultUnit("KG", "Kilogram", 3), new DefaultUnit("G", "Gram", 0),
            new DefaultUnit("L", "Litre", 3), new DefaultUnit("M", "Metre", 2),
            new DefaultUnit("HR", "Hour", 2));

    private static final Set<String> STATUS_FILTERS = Set.of("ACTIVE", "ARCHIVED", "ALL");
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGE = 100_000;

    private final InventoryRepository repo;
    private final PermissionService permissions;
    private final OrganizationService organization;
    private final AuditService audit;

    public InventoryService(InventoryRepository repo, PermissionService permissions,
                            OrganizationService organization, AuditService audit) {
        this.repo = repo;
        this.permissions = permissions;
        this.organization = organization;
        this.audit = audit;
    }

    // ================= units of measure =================

    @Transactional(readOnly = true)
    public List<UomView> listUnits() {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.PRODUCT_READ);
        return repo.listUnits(ctx.tenantId());
    }

    @Transactional
    public UomView createUnit(UomCreateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.PRODUCT_MANAGE);
        UomView created = repo.insertUnit(ctx.tenantId(), ctx.userId(), r.code().trim().toUpperCase(Locale.ROOT),
                r.name().trim(), r.decimalPlaces());
        audit.record("uom.created", "uom", created.id(), null, AuditService.summary(null, created));
        return created;
    }

    @Transactional
    public UomView updateUnit(UUID id, UomUpdateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.PRODUCT_MANAGE);
        UomView before = repo.findUnit(ctx.tenantId(), id).orElseThrow(InventoryService::notFound);
        UomView after = repo.updateUnit(ctx.tenantId(), id, ctx.userId(), r.name().trim(), r.status(), r.version())
                .orElseThrow(InventoryService::stale);
        audit.record("uom.updated", "uom", id, null, AuditService.summary(before, after));
        return after;
    }

    /** Idempotent: units that already exist are left alone. */
    @Transactional
    public DefaultsResult addDefaultUnits() {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.PRODUCT_MANAGE);
        List<String> created = new ArrayList<>();
        for (DefaultUnit unit : DEFAULT_UNITS) {
            if (repo.insertUnitIfAbsent(ctx.tenantId(), ctx.userId(), unit.code(), unit.name(), unit.decimals()) == 1) {
                created.add(unit.code());
            }
        }
        if (!created.isEmpty()) {
            audit.record("uom.defaults_added", "uom", null, null,
                    AuditService.summary(null, AuditService.details("codes", created)));
        }
        return new DefaultsResult(created.size());
    }

    // ================= categories =================

    @Transactional(readOnly = true)
    public List<CategoryView> listCategories(UUID companyId) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.PRODUCT_READ);
        organization.requireCompany(companyId);
        return repo.listCategories(ctx.tenantId(), companyId);
    }

    @Transactional
    public CategoryView createCategory(UUID companyId, CategoryRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.PRODUCT_MANAGE);
        organization.requireCompany(companyId);
        CategoryView created = repo.insertCategory(ctx.tenantId(), companyId, ctx.userId(), r.name().trim());
        audit.record("product_category.created", "product_category", created.id(), companyId,
                AuditService.summary(null, created));
        return created;
    }

    // ================= products =================

    @Transactional(readOnly = true)
    public ProductPage listProducts(UUID companyId, String q, String status, UUID categoryId, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.PRODUCT_READ);
        organization.requireCompany(companyId);
        if (!STATUS_FILTERS.contains(status)) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "invalid_status");
        }
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.min(Math.max(page, 0), MAX_PAGE);
        List<ProductView> rows = repo.listProducts(ctx.tenantId(), companyId, q, status, categoryId,
                safeSize + 1, (long) safePage * safeSize);
        boolean hasMore = rows.size() > safeSize;
        return new ProductPage(hasMore ? List.copyOf(rows.subList(0, safeSize)) : rows, safePage, safeSize, hasMore);
    }

    @Transactional
    public ProductView createProduct(UUID companyId, ProductCreateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(InventoryPermissions.PRODUCT_MANAGE);
        organization.requireCompany(companyId);

        if (!"GOODS".equals(r.kind()) && !"NONE".equals(r.tracking())) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "invalid_tracking");
        }
        UomView unit = repo.findUnit(tenant, r.baseUomId())
                .orElseThrow(() -> new BusinessRuleException(HttpStatus.BAD_REQUEST, "unknown_unit"));
        if (!"ACTIVE".equals(unit.status())) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "unit_archived");
        }

        // A category from another company is rejected by the composite foreign key (422).
        UUID id = repo.insertProduct(tenant, companyId, ctx.userId(), r.sku().trim().toUpperCase(Locale.ROOT),
                r.name().trim(), blankToNull(r.description()), r.categoryId(), r.baseUomId(), r.kind(), r.tracking());
        ProductView created = repo.findProduct(tenant, companyId, id).orElseThrow();
        audit.record("product.created", "product", id, companyId, AuditService.summary(null, created));
        return created;
    }

    @Transactional
    public ProductView updateProduct(UUID companyId, UUID id, ProductUpdateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(InventoryPermissions.PRODUCT_MANAGE);
        organization.requireCompany(companyId);

        ProductView before = repo.findProduct(tenant, companyId, id).orElseThrow(InventoryService::notFound);
        int rows = repo.updateProduct(tenant, companyId, id, ctx.userId(), r.name().trim(),
                blankToNull(r.description()), r.categoryId(), r.status(), r.version());
        if (rows == 0) {
            throw stale();
        }
        ProductView after = repo.findProduct(tenant, companyId, id).orElseThrow();
        audit.record("product.updated", "product", id, companyId, AuditService.summary(before, after));
        return after;
    }

    // ================= helpers =================

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static BusinessRuleException notFound() {
        return new BusinessRuleException(HttpStatus.NOT_FOUND, "not_found");
    }

    private static BusinessRuleException stale() {
        return new BusinessRuleException(HttpStatus.CONFLICT, "stale_version");
    }
}