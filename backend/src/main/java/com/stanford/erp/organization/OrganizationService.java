package com.stanford.erp.organization;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.organization.OrganizationDtos.CompanyRequest;
import com.stanford.erp.organization.OrganizationDtos.CompanyUpdateRequest;
import com.stanford.erp.organization.OrganizationDtos.CompanyView;
import com.stanford.erp.organization.OrganizationDtos.UnitRequest;
import com.stanford.erp.organization.OrganizationDtos.UnitView;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrganizationService {

    private final OrganizationRepository repo;
    private final PermissionService permissions;
    private final AuditService audit;

    public OrganizationService(OrganizationRepository repo, PermissionService permissions, AuditService audit) {
        this.repo = repo;
        this.permissions = permissions;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<CompanyView> listCompanies() {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(OrgPermissions.COMPANY_READ);
        return repo.listCompanies(ctx.tenantId());
    }

    @Transactional(readOnly = true)
    public CompanyView getCompany(UUID id) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(OrgPermissions.COMPANY_READ);
        return repo.findCompany(ctx.tenantId(), id).orElseThrow(notFound());
    }

    @Transactional
    public CompanyView createCompany(CompanyRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(OrgPermissions.COMPANY_MANAGE);
        String timezone = validTimezone(r.timezone() == null || r.timezone().isBlank() ? "UTC" : r.timezone());
        CompanyView created = repo.insertCompany(ctx.tenantId(), ctx.userId(), normalizeCode(r.code()), r, timezone);
        audit.record("company.created", "company", created.id(), created.id(),
                AuditService.summary(null, created));
        return created;
    }

    @Transactional
    public CompanyView updateCompany(UUID id, CompanyUpdateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(OrgPermissions.COMPANY_MANAGE);
        CompanyView before = repo.findCompany(ctx.tenantId(), id).orElseThrow(notFound());
        CompanyView after = repo.updateCompany(ctx.tenantId(), id, ctx.userId(), r.name(), r.legalName(),
                validTimezone(r.timezone())).orElseThrow(notFound());
        audit.record("company.updated", "company", id, id, AuditService.summary(before, after));
        return after;
    }

    @Transactional(readOnly = true)
    public List<UnitView> listUnits(UUID companyId, UnitKind kind) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(OrgPermissions.STRUCTURE_READ);
        repo.findCompany(ctx.tenantId(), companyId).orElseThrow(notFound());
        return repo.listUnits(kind, ctx.tenantId(), companyId);
    }

    @Transactional
    public UnitView createUnit(UUID companyId, UnitKind kind, UnitRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(OrgPermissions.STRUCTURE_MANAGE);
        if (r.branchId() != null && !kind.hasBranch()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "branchId is not valid for this type");
        }
        if (r.address() != null && !kind.hasAddress()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "address is not valid for this type");
        }
        // Under RLS another tenant's company is invisible here, so this answers 404 for it.
        repo.findCompany(ctx.tenantId(), companyId).orElseThrow(notFound());
        UnitView created = repo.insertUnit(kind, ctx.tenantId(), companyId, ctx.userId(), normalizeCode(r.code()), r);
        String entityType = kind.name().toLowerCase(Locale.ROOT);
        audit.record(entityType + ".created", entityType, created.id(), companyId,
                AuditService.summary(null, created));
        return created;
    }

    /** For other modules; they apply their own permission checks. Other tenants' warehouses are invisible (RLS). */
    @Transactional(readOnly = true)
    public Optional<OrganizationDtos.WarehouseRef> findWarehouse(UUID warehouseId) {
        RequestContext ctx = ContextHolder.requireTenant();
        return repo.findWarehouse(ctx.tenantId(), warehouseId);
    }

    @Transactional(readOnly = true)
    public List<OrganizationDtos.WarehouseRef> listActiveWarehouses(UUID companyId) {
        RequestContext ctx = ContextHolder.requireTenant();
        return repo.listActiveWarehouses(ctx.tenantId(), companyId);
    }

    private static String normalizeCode(String code) {
        return code.trim().toUpperCase(Locale.ROOT);
    }

    private static String validTimezone(String tz) {
        String value = tz.trim();
        if (!ZoneId.getAvailableZoneIds().contains(value)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unknown timezone");
        }
        return value;
    }

    private static Supplier<ResponseStatusException> notFound() {
        return () -> new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    /** For other modules, like requireCompany, when they also need the company's currency or time zone. */
    @Transactional(readOnly = true)
    public OrganizationDtos.CompanyRef companyRef(UUID companyId) {
        RequestContext ctx = ContextHolder.requireTenant();
        CompanyView c = repo.findCompany(ctx.tenantId(), companyId).orElseThrow(notFound());
        return new OrganizationDtos.CompanyRef(c.id(), c.baseCurrency(), c.timezone());
    }

    /** For other modules: confirms the company exists in the current tenant (RLS hides other tenants'). No permission check. */
    @Transactional(readOnly = true)
    public void requireCompany(UUID companyId) {
        RequestContext ctx = ContextHolder.requireTenant();
        repo.findCompany(ctx.tenantId(), companyId).orElseThrow(notFound());
    }
}