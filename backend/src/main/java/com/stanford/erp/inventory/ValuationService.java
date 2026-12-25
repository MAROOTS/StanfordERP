package com.stanford.erp.inventory;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.inventory.StockDtos.Paged;
import com.stanford.erp.inventory.ValuationDtos.RevaluationRequest;
import com.stanford.erp.inventory.ValuationDtos.ValuationPage;
import com.stanford.erp.inventory.ValuationDtos.ValueDiscrepancy;
import com.stanford.erp.inventory.ValuationDtos.ValueEntryView;
import com.stanford.erp.inventory.ValuationDtos.ValueReconciliation;
import com.stanford.erp.inventory.ValuationDtos.ValueView;
import com.stanford.erp.organization.OrganizationDtos.CompanyRef;
import com.stanford.erp.organization.OrganizationService;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.document.Decimals;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Puts a value on every movement, and answers what stock is worth. */
@Service
public class ValuationService {

    private static final BigDecimal MAX_UNIT_COST = new BigDecimal("999999999999");

    private final ValuationRepository repo;
    private final InventoryRepository inventory;
    private final OrganizationService organization;
    private final PermissionService permissions;
    private final AuditService audit;

    public ValuationService(ValuationRepository repo, InventoryRepository inventory, OrganizationService organization,
                            PermissionService permissions, AuditService audit) {
        this.repo = repo;
        this.inventory = inventory;
        this.organization = organization;
        this.permissions = permissions;
        this.audit = audit;
    }

    // ================= costing, called for every movement except transfers =================

    /**
     * Costs one movement in the posting transaction. Call it before touching the balance row: a product's value is
     * always locked before its balances, so the two cannot deadlock.
     *
     * @param unitCost what arriving goods cost, or what returned goods had cost; null means the average
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void post(CompanyRef company, UUID productId, UUID movementId, BigDecimal signedQuantity, BigDecimal unitCost) {
        RequestContext ctx = ContextHolder.requireTenant();
        int decimals = decimals(company);
        StockCost before = repo.lock(ctx.tenantId(), company.id(), productId);
        StockCost after;
        if (signedQuantity.signum() > 0) {
            after = before.plus(signedQuantity, before.valueIn(signedQuantity, unitCost, decimals));
        } else {
            BigDecimal leaving = signedQuantity.negate();
            if (leaving.compareTo(before.quantity()) > 0) {
                throw new BusinessRuleException(HttpStatus.CONFLICT, "insufficient_stock");   // not even across all warehouses
            }
            after = before.minus(leaving, before.valueOut(leaving, unitCost, decimals));
        }
        repo.addEntry(ctx.tenantId(), company.id(), productId, "MOVEMENT", movementId, before, after, null, ctx.userId());
    }

    static BigDecimal checkedCost(BigDecimal unitCost) {
        return Decimals.checked(unitCost, MAX_UNIT_COST, 6, "invalid_unit_cost");
    }

    // ================= revaluation =================

    /** Repeating the same request changes nothing, so a retry is safe. */
    @Transactional
    public ValueView revalue(UUID companyId, UUID productId, RevaluationRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(InventoryPermissions.COST_ADJUST);
        CompanyRef company = organization.companyRef(companyId);
        requireProduct(tenant, companyId, productId);
        BigDecimal unitCost = checkedCost(r.unitCost());
        StockCost before = repo.lock(tenant, companyId, productId);
        if (before.quantity().signum() == 0) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "nothing_on_hand");
        }
        ValueView was = repo.find(tenant, companyId, productId, company.baseCurrency());
        StockCost after = before.revalued(unitCost, decimals(company));
        if (after.value().compareTo(before.value()) != 0) {
            repo.addEntry(tenant, companyId, productId, "REVALUATION", null, before, after, r.note().trim(), ctx.userId());
        } else if (before.unitCost() == null) {
            repo.setUnitCost(tenant, companyId, productId, after.unitCost());
        } else {
            return was;
        }
        ValueView now = repo.find(tenant, companyId, productId, company.baseCurrency());
        audit.record("stock.revalued", "stock", productId, companyId, AuditService.summary(
                AuditService.details("sku", was.sku(), "quantity", was.quantity(), "unitCost", was.unitCost(), "value", was.value()),
                AuditService.details("unitCost", now.unitCost(), "value", now.value(), "reason", r.note().trim())));
        return now;
    }

    // ================= reads =================

    @Transactional(readOnly = true)
    public ValuationPage list(UUID companyId, String q, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.COST_READ);
        String currency = organization.companyRef(companyId).baseCurrency();
        int safeSize = StockService.clampSize(size);
        int safePage = StockService.clampPage(page);
        Paged<ValueView> rows = StockService.paged(repo.list(ctx.tenantId(), companyId, currency, q, safeSize + 1,
                (long) safePage * safeSize), safePage, safeSize);
        return new ValuationPage(rows.items(), safePage, safeSize, rows.hasMore(), currency,
                Decimals.money(repo.total(ctx.tenantId(), companyId), currency));
    }

    @Transactional(readOnly = true)
    public Paged<ValueEntryView> entries(UUID companyId, UUID productId, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.COST_READ);
        String currency = organization.companyRef(companyId).baseCurrency();
        requireProduct(ctx.tenantId(), companyId, productId);
        int safeSize = StockService.clampSize(size);
        int safePage = StockService.clampPage(page);
        return StockService.paged(repo.entries(ctx.tenantId(), companyId, productId, currency, safeSize + 1,
                (long) safePage * safeSize), safePage, safeSize);
    }

    /** Proves the values equal their ledger and cover exactly the stock in the warehouses. */
    @Transactional(readOnly = true)
    public ValueReconciliation reconcile(UUID companyId) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.COST_READ);
        List<ValueDiscrepancy> found = repo.reconcile(ctx.tenantId(), companyId, organization.companyRef(companyId).baseCurrency());
        return new ValueReconciliation(found.isEmpty(), found);
    }

    // ================= helpers =================

    private void requireProduct(UUID tenant, UUID companyId, UUID productId) {
        inventory.findProduct(tenant, companyId, productId)
                .orElseThrow(() -> new BusinessRuleException(HttpStatus.NOT_FOUND, "not_found"));
    }

    private static int decimals(CompanyRef company) {
        return Math.max(Decimals.currencyDecimals(company.baseCurrency()), 0);
    }
}
