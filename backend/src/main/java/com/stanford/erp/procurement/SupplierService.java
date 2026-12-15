package com.stanford.erp.procurement;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.organization.OrganizationService;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import com.stanford.erp.procurement.SupplierDtos.SupplierCreateRequest;
import com.stanford.erp.procurement.SupplierDtos.SupplierPage;
import com.stanford.erp.procurement.SupplierDtos.SupplierUpdateRequest;
import com.stanford.erp.procurement.SupplierDtos.SupplierView;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SupplierService {

    private static final Set<String> STATUS_FILTERS = Set.of("ACTIVE", "ARCHIVED", "ALL");
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGE = 100_000;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE = Pattern.compile("^[0-9+()\\-.\\s]{3,40}$");
    private static final Pattern TAX_PIN = Pattern.compile("^[A-Z0-9]{5,20}$");

    private final SupplierRepository repo;
    private final PermissionService permissions;
    private final OrganizationService organization;
    private final AuditService audit;

    public SupplierService(SupplierRepository repo, PermissionService permissions,
                           OrganizationService organization, AuditService audit) {
        this.repo = repo;
        this.permissions = permissions;
        this.organization = organization;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public SupplierPage list(UUID companyId, String q, String status, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(ProcurementPermissions.SUPPLIER_READ);
        organization.requireCompany(companyId);
        if (!STATUS_FILTERS.contains(status)) {
            throw bad("invalid_status");
        }
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.min(Math.max(page, 0), MAX_PAGE);
        List<SupplierView> rows = repo.list(ctx.tenantId(), companyId, q, status, safeSize + 1, (long) safePage * safeSize);
        boolean hasMore = rows.size() > safeSize;
        return new SupplierPage(hasMore ? List.copyOf(rows.subList(0, safeSize)) : rows, safePage, safeSize, hasMore);
    }

    @Transactional
    public SupplierView create(UUID companyId, SupplierCreateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(ProcurementPermissions.SUPPLIER_MANAGE);
        organization.requireCompany(companyId);
        Fields fields = fields(r.email(), r.phone(), r.taxPin(), r.address(), r.currency());
        UUID id = repo.insert(ctx.tenantId(), companyId, ctx.userId(), r.code().trim().toUpperCase(Locale.ROOT),
                r.name().trim(), fields.email(), fields.phone(), fields.taxPin(), fields.address(),
                r.paymentTermsDays(), fields.currency());
        SupplierView created = repo.find(ctx.tenantId(), companyId, id).orElseThrow();
        audit.record("supplier.created", "supplier", id, companyId, AuditService.summary(null, created));
        return created;
    }

    @Transactional
    public SupplierView update(UUID companyId, UUID id, SupplierUpdateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(ProcurementPermissions.SUPPLIER_MANAGE);
        organization.requireCompany(companyId);
        SupplierView before = repo.find(tenant, companyId, id).orElseThrow(SupplierService::notFound);
        Fields fields = fields(r.email(), r.phone(), r.taxPin(), r.address(), r.currency());
        int rows = repo.update(tenant, companyId, id, ctx.userId(), r.name().trim(), fields.email(), fields.phone(),
                fields.taxPin(), fields.address(), r.paymentTermsDays(), fields.currency(), r.status(), r.version());
        if (rows == 0) {
            throw stale();
        }
        SupplierView after = repo.find(tenant, companyId, id).orElseThrow();
        audit.record("supplier.updated", "supplier", id, companyId, AuditService.summary(before, after));
        return after;
    }

    private record Fields(String email, String phone, String taxPin, String address, String currency) {}

    private static Fields fields(String email, String phone, String taxPin, String address, String currency) {
        return new Fields(email(email), phone(phone), taxPin(taxPin), blankToNull(address), currency(currency));
    }

    private static String email(String raw) {
        String value = blankToNull(raw);
        if (value != null && !EMAIL.matcher(value).matches()) {
            throw bad("invalid_email");
        }
        return value;
    }

    private static String phone(String raw) {
        String value = blankToNull(raw);
        if (value != null && !PHONE.matcher(value).matches()) {
            throw bad("invalid_phone");
        }
        return value;
    }

    private static String taxPin(String raw) {
        String value = blankToNull(raw);
        if (value == null) {
            return null;
        }
        value = value.replace(" ", "").toUpperCase(Locale.ROOT);
        if (!TAX_PIN.matcher(value).matches()) {
            throw bad("invalid_tax_pin");
        }
        return value;
    }

    private static String currency(String raw) {
        String value = blankToNull(raw);
        if (value == null) {
            return null;
        }
        value = value.toUpperCase(Locale.ROOT);
        if (!value.matches("[A-Z]{3}")) {
            throw bad("invalid_currency");
        }
        return value;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static BusinessRuleException bad(String code) {
        return new BusinessRuleException(HttpStatus.BAD_REQUEST, code);
    }

    private static BusinessRuleException notFound() {
        return new BusinessRuleException(HttpStatus.NOT_FOUND, "not_found");
    }

    private static BusinessRuleException stale() {
        return new BusinessRuleException(HttpStatus.CONFLICT, "stale_version");
    }
}