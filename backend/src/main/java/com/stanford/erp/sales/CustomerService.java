package com.stanford.erp.sales;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.organization.OrganizationDtos.CompanyRef;
import com.stanford.erp.organization.OrganizationService;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.document.Decimals;
import com.stanford.erp.platform.document.LineAmounts;
import com.stanford.erp.platform.document.PartyFields;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import com.stanford.erp.sales.CustomerDtos.CustomerCreateRequest;
import com.stanford.erp.sales.CustomerDtos.CustomerUpdateRequest;
import com.stanford.erp.sales.CustomerDtos.CustomerView;
import com.stanford.erp.sales.CustomerDtos.Page;
import com.stanford.erp.sales.CustomerDtos.PriceListCreateRequest;
import com.stanford.erp.sales.CustomerDtos.PriceListUpdateRequest;
import com.stanford.erp.sales.CustomerDtos.PriceListView;
import com.stanford.erp.sales.CustomerDtos.PriceView;
import com.stanford.erp.sales.CustomerRepository.Details;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Customers and price lists. Prices are copied onto orders, so changing a list never changes an existing order. */
@Service
public class CustomerService {

    private static final Set<String> STATUS_FILTERS = Set.of("ACTIVE", "ARCHIVED", "ALL");
    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_PAGE = 100_000;

    private final CustomerRepository repo;
    private final PermissionService permissions;
    private final OrganizationService organization;
    private final AuditService audit;

    public CustomerService(CustomerRepository repo, PermissionService permissions, OrganizationService organization,
                           AuditService audit) {
        this.repo = repo;
        this.permissions = permissions;
        this.organization = organization;
        this.audit = audit;
    }

    // ================= customers =================

    @Transactional(readOnly = true)
    public Page<CustomerView> list(UUID companyId, String q, String status, int page, int size) {
        RequestContext ctx = enter(companyId, SalesPermissions.CUSTOMER_READ);
        if (!STATUS_FILTERS.contains(status)) {
            throw bad("invalid_status");
        }
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.min(Math.max(page, 0), MAX_PAGE);
        return Page.of(repo.list(ctx.tenantId(), companyId, q, status, safeSize + 1, (long) safePage * safeSize), safePage, safeSize);
    }

    @Transactional
    public CustomerView create(UUID companyId, CustomerCreateRequest r) {
        RequestContext ctx = enter(companyId, SalesPermissions.CUSTOMER_MANAGE);
        Details d = check(ctx.tenantId(), companyId, null, r.name(), r.email(), r.phone(), r.taxPin(), r.billingAddress(),
                r.deliveryAddress(), r.paymentTermsDays(), r.currency(), r.priceListId());
        UUID id = repo.insert(ctx.tenantId(), companyId, ctx.userId(), r.code().trim().toUpperCase(Locale.ROOT), d);
        CustomerView created = repo.find(ctx.tenantId(), companyId, id).orElseThrow();
        audit.record("customer.created", "customer", id, companyId, AuditService.summary(null, created));
        return created;
    }

    @Transactional
    public CustomerView update(UUID companyId, UUID id, CustomerUpdateRequest r) {
        RequestContext ctx = enter(companyId, SalesPermissions.CUSTOMER_MANAGE);
        CustomerView before = repo.find(ctx.tenantId(), companyId, id).orElseThrow(CustomerService::notFound);
        Details d = check(ctx.tenantId(), companyId, before.priceListId(), r.name(), r.email(), r.phone(), r.taxPin(),
                r.billingAddress(), r.deliveryAddress(), r.paymentTermsDays(), r.currency(), r.priceListId());
        if (repo.update(ctx.tenantId(), companyId, id, ctx.userId(), d, r.status(), r.version()) == 0) {
            throw stale();
        }
        CustomerView after = repo.find(ctx.tenantId(), companyId, id).orElseThrow();
        audit.record("customer.updated", "customer", id, companyId, AuditService.summary(before, after));
        return after;
    }

    private Details check(UUID tenant, UUID companyId, UUID currentList, String name, String email, String phone,
                          String taxPin, String billing, String delivery, int terms, String currency, UUID priceListId) {
        CompanyRef company = organization.companyRef(companyId);
        PriceListView list = priceListId == null ? null
                : repo.findPriceList(tenant, companyId, priceListId).orElseThrow(() -> bad("unknown_price_list"));
        if (list != null && !"ACTIVE".equals(list.status()) && !priceListId.equals(currentList)) {
            throw bad("price_list_archived");   // customers who already have it keep it
        }
        String code = PartyFields.blankToNull(currency);
        code = code != null ? currency(code) : list != null ? list.currency() : company.baseCurrency();
        if (list != null && !list.currency().equals(code)) {
            throw bad("price_list_currency");
        }
        return new Details(name.trim(), PartyFields.email(email), PartyFields.phone(phone), PartyFields.taxPin(taxPin),
                PartyFields.blankToNull(billing), PartyFields.blankToNull(delivery), terms, code, priceListId);
    }

    // ================= price lists =================

    @Transactional(readOnly = true)
    public List<PriceListView> priceLists(UUID companyId) {
        return repo.priceLists(enter(companyId, SalesPermissions.PRICE_READ).tenantId(), companyId);
    }

    @Transactional
    public PriceListView createPriceList(UUID companyId, PriceListCreateRequest r) {
        RequestContext ctx = enter(companyId, SalesPermissions.PRICE_MANAGE);
        UUID id = repo.insertPriceList(ctx.tenantId(), companyId, ctx.userId(), r.code().trim().toUpperCase(Locale.ROOT),
                r.name().trim(), currency(r.currency()));
        PriceListView created = priceList(ctx, companyId, id);
        audit.record("price_list.created", "price_list", id, companyId, AuditService.summary(null, created));
        return created;
    }

    @Transactional
    public PriceListView updatePriceList(UUID companyId, UUID id, PriceListUpdateRequest r) {
        RequestContext ctx = enter(companyId, SalesPermissions.PRICE_MANAGE);
        PriceListView before = priceList(ctx, companyId, id);
        if (repo.updatePriceList(ctx.tenantId(), companyId, id, ctx.userId(), r.name().trim(), r.status(), r.version()) == 0) {
            throw stale();
        }
        PriceListView after = priceList(ctx, companyId, id);
        audit.record("price_list.updated", "price_list", id, companyId, AuditService.summary(before, after));
        return after;
    }

    @Transactional(readOnly = true)
    public Page<PriceView> prices(UUID companyId, UUID id, String q, int page, int size) {
        RequestContext ctx = enter(companyId, SalesPermissions.PRICE_READ);
        PriceListView list = priceList(ctx, companyId, id);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.min(Math.max(page, 0), MAX_PAGE);
        return Page.of(repo.prices(ctx.tenantId(), id, list.currency(), q, safeSize + 1, (long) safePage * safeSize),
                safePage, safeSize);
    }

    @Transactional
    public void setPrice(UUID companyId, UUID id, UUID productId, BigDecimal price) {
        RequestContext ctx = enter(companyId, SalesPermissions.PRICE_MANAGE);
        PriceListView list = priceList(ctx, companyId, id);
        LineAmounts.checkedPrice(price);
        BigDecimal before = repo.price(ctx.tenantId(), id, productId).orElse(null);
        try {
            repo.setPrice(ctx.tenantId(), companyId, id, productId, ctx.userId(), price);
        } catch (DataIntegrityViolationException e) {
            throw bad("unknown_product");   // the key to products includes the company
        }
        recordPrice(list, companyId, productId, before, price);
    }

    @Transactional
    public void removePrice(UUID companyId, UUID id, UUID productId) {
        RequestContext ctx = enter(companyId, SalesPermissions.PRICE_MANAGE);
        PriceListView list = priceList(ctx, companyId, id);
        BigDecimal before = repo.price(ctx.tenantId(), id, productId).orElseThrow(CustomerService::notFound);
        repo.removePrice(ctx.tenantId(), id, productId);
        recordPrice(list, companyId, productId, before, null);
    }

    private void recordPrice(PriceListView list, UUID companyId, UUID productId, BigDecimal before, BigDecimal after) {
        audit.record("price.changed", "price_list", list.id(), companyId, AuditService.summary(
                before == null ? null : AuditService.details("productId", productId, "unitPrice", Decimals.plain(before)),
                after == null ? null : AuditService.details("productId", productId, "unitPrice", Decimals.plain(after))));
    }

    private PriceListView priceList(RequestContext ctx, UUID companyId, UUID id) {
        return repo.findPriceList(ctx.tenantId(), companyId, id).orElseThrow(CustomerService::notFound);
    }

    // ================= helpers =================

    private RequestContext enter(UUID companyId, String permission) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(permission);
        organization.requireCompany(companyId);
        return ctx;
    }

    private static String currency(String raw) {
        String code = raw.trim().toUpperCase(Locale.ROOT);
        if (Decimals.currencyDecimals(code) < 0) {
            throw bad("invalid_currency");
        }
        return code;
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
