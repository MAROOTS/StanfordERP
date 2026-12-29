package com.stanford.erp.inventory;

import static com.stanford.erp.platform.document.RequestFingerprint.text;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.inventory.InventoryDtos.ProductView;
import com.stanford.erp.inventory.StockCountDtos.AddLineRequest;
import com.stanford.erp.inventory.StockCountDtos.ApproveRequest;
import com.stanford.erp.inventory.StockCountDtos.CountSummary;
import com.stanford.erp.inventory.StockCountDtos.CountView;
import com.stanford.erp.inventory.StockCountDtos.FoundCost;
import com.stanford.erp.inventory.StockCountDtos.LineView;
import com.stanford.erp.inventory.StockCountDtos.ReasonRequest;
import com.stanford.erp.inventory.StockCountDtos.RecordRequest;
import com.stanford.erp.inventory.StockCountDtos.SettingsRequest;
import com.stanford.erp.inventory.StockCountDtos.SettingsView;
import com.stanford.erp.inventory.StockCountDtos.StartRequest;
import com.stanford.erp.inventory.StockCountDtos.SubmitRequest;
import com.stanford.erp.inventory.StockCountRepository.Difference;
import com.stanford.erp.inventory.StockCountRepository.Existing;
import com.stanford.erp.inventory.StockCountRepository.Header;
import com.stanford.erp.inventory.StockCountRepository.Line;
import com.stanford.erp.inventory.StockCountRepository.Totals;
import com.stanford.erp.inventory.StockDtos.Paged;
import com.stanford.erp.inventory.StockDtos.WarehouseView;
import com.stanford.erp.inventory.StockService.CountedDifference;
import com.stanford.erp.inventory.StockService.DocumentSource;
import com.stanford.erp.organization.OrganizationDtos.CompanyRef;
import com.stanford.erp.organization.OrganizationDtos.WarehouseRef;
import com.stanford.erp.organization.OrganizationService;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.document.Decimals;
import com.stanford.erp.platform.document.DocumentNumbers;
import com.stanford.erp.platform.document.RequestFingerprint;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lifecycle: COUNTING, SUBMITTED (and back, to count again), POSTED; or CANCELLED while counting. Nothing touches the
 * stock until someone other than the counters approves. The database guards the same rules.
 */
@Service
public class StockCountService {

    public record Result<T>(T body, boolean created) {}

    private static final String COUNTING = "COUNTING";
    private static final String SUBMITTED = "SUBMITTED";
    private static final Set<String> STATUSES = Set.of(COUNTING, SUBMITTED, "POSTED", "CANCELLED");
    private static final Set<String> SHOW = Set.of("ALL", "UNCOUNTED", "DIFFERENT", "PROBLEM");
    private static final int MAX_LINES = 5000;

    private final StockCountRepository repo;
    private final StockService stock;
    private final LotService lots;
    private final InventoryRepository inventory;
    private final DocumentNumbers numbers;
    private final OrganizationService organization;
    private final PermissionService permissions;
    private final AuditService audit;

    public StockCountService(StockCountRepository repo, StockService stock, LotService lots, InventoryRepository inventory,
                             DocumentNumbers numbers, OrganizationService organization, PermissionService permissions, AuditService audit) {
        this.repo = repo;
        this.stock = stock;
        this.lots = lots;
        this.inventory = inventory;
        this.numbers = numbers;
        this.organization = organization;
        this.permissions = permissions;
        this.audit = audit;
    }

    // ================= settings =================

    @Transactional(readOnly = true)
    public SettingsView settings(UUID companyId) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.COUNT_READ);
        organization.requireCompany(companyId);
        return repo.settings(ctx.tenantId(), companyId);
    }

    @Transactional
    public SettingsView updateSettings(UUID companyId, SettingsRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.SETTINGS_MANAGE);
        organization.requireCompany(companyId);
        SettingsView before = repo.settings(ctx.tenantId(), companyId);
        if (repo.saveSettings(ctx.tenantId(), companyId, ctx.userId(), r.allowSelfCountApproval(), r.version()) == 0) {
            throw conflict("stale_version");
        }
        SettingsView after = repo.settings(ctx.tenantId(), companyId);
        audit.record("inventory_settings.updated", "inventory_settings", companyId, companyId, AuditService.summary(before, after));
        return after;
    }

    // ================= reads =================

    /** Lets counters pick a warehouse without needing access to stock levels. */
    @Transactional(readOnly = true)
    public List<WarehouseView> warehouses(UUID companyId) {
        permissions.require(InventoryPermissions.COUNT_READ);
        organization.requireCompany(companyId);
        return organization.listActiveWarehouses(companyId).stream().map(w -> new WarehouseView(w.id(), w.code(), w.name())).toList();
    }

    @Transactional(readOnly = true)
    public Paged<CountSummary> list(UUID companyId, UUID warehouseId, String status, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.COUNT_READ);
        organization.requireCompany(companyId);
        String filter = blankToNull(status);
        if (filter != null && !STATUSES.contains(filter)) {
            throw bad("invalid_status");
        }
        int safeSize = StockService.clampSize(size);
        int safePage = StockService.clampPage(page);
        return StockService.paged(repo.list(ctx.tenantId(), companyId, warehouseId, filter, safeSize + 1,
                (long) safePage * safeSize), safePage, safeSize);
    }

    @Transactional(readOnly = true)
    public CountView get(UUID companyId, UUID id) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.COUNT_READ);
        return view(ctx, organization.companyRef(companyId), id);
    }

    @Transactional(readOnly = true)
    public Paged<LineView> lines(UUID companyId, UUID id, String show, String q, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.COUNT_READ);
        CompanyRef company = organization.companyRef(companyId);
        repo.find(ctx.tenantId(), companyId, id).orElseThrow(StockCountService::notFound);
        if (!SHOW.contains(show)) {
            throw bad("invalid_filter");
        }
        int safeSize = StockService.clampSize(size);
        int safePage = StockService.clampPage(page);
        return StockService.paged(repo.lines(ctx.tenantId(), id, decimals(company), visibleCurrency(company), show, q,
                safeSize + 1, (long) safePage * safeSize), safePage, safeSize);
    }

    // ================= counting =================

    @Transactional
    public Result<CountView> start(UUID companyId, StartRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(InventoryPermissions.COUNT_RECORD);
        CompanyRef company = organization.companyRef(companyId);

        String hash = RequestFingerprint.of(List.of(companyId, r.warehouseId(), text(r.categoryId()), text(r.reason())));
        Existing existing = repo.findByKey(tenant, r.idempotencyKey()).orElse(null);
        if (existing != null) {
            RequestFingerprint.requireSame(existing.requestHash(), hash);
            return new Result<>(view(ctx, company, existing.id()), false);
        }

        WarehouseRef warehouse = stock.warehouse(companyId, r.warehouseId(), false);   // archived ones may still hold stock
        if (r.categoryId() != null && inventory.listCategories(tenant, companyId).stream().noneMatch(c -> c.id().equals(r.categoryId()))) {
            throw bad("unknown_category");
        }
        if (repo.hasOpenCount(tenant, companyId, warehouse.id())) {
            throw conflict("count_in_progress");
        }
        String number = numbers.next(tenant, companyId, "SC", company.today().getYear());
        UUID id;
        try {
            id = repo.insert(tenant, companyId, ctx.userId(), number, warehouse.id(), r.categoryId(), r.reason().trim(),
                    r.idempotencyKey(), hash);
        } catch (DuplicateKeyException e) {
            String cause = String.valueOf(e.getMostSpecificCause().getMessage());
            throw cause.contains("stock_counts_one_open_uq") ? conflict("count_in_progress") : e;   // someone was just ahead
        }
        if (repo.fillSheet(tenant, companyId, id, warehouse.id(), r.categoryId(), MAX_LINES + 1) > MAX_LINES) {
            throw bad("count_too_large");
        }
        CountView started = view(ctx, company, id);
        audit.record("stock_count.started", "stock_count", id, companyId, AuditService.summary(null, AuditService.details(
                "number", number, "warehouse", warehouse.code(), "category", started.categoryName(), "reason", started.reason(),
                "lines", started.lines())));
        return new Result<>(started, true);
    }

    @Transactional
    public Result<LineView> addLine(UUID companyId, UUID id, AddLineRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(InventoryPermissions.COUNT_RECORD);
        CompanyRef company = organization.companyRef(companyId);
        lockWhileCounting(ctx, companyId, id);
        ProductView product = stock.stockableProduct(tenant, companyId, r.productId(), false);
        UUID lotId = lots.found(companyId, product, blankToNull(r.lotCode()), r.expiresOn());
        Optional<UUID> added = repo.addLine(tenant, companyId, id, r.productId(), lotId);
        UUID lineId = added.orElseGet(() -> repo.lineOf(tenant, id, r.productId(), lotId));
        return new Result<>(lineView(tenant, company, id, lineId), added.isPresent());
    }

    /** People can count different lines at the same time. For one line, the version tells whether someone was ahead. */
    @Transactional
    public LineView record(UUID companyId, UUID id, UUID lineId, RecordRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(InventoryPermissions.COUNT_RECORD);
        CompanyRef company = organization.companyRef(companyId);
        Header count = lockWhileCounting(ctx, companyId, id);
        Line before = repo.lockLine(tenant, id, lineId).orElseThrow(StockCountService::notFound);
        BigDecimal counted = r.counted() == null ? null : checked(r.counted(), before);
        String note = blankToNull(r.note());

        if (before.version() != r.version()) {
            boolean retry = before.version() == r.version() + 1 && sameNumber(before.counted(), counted)
                    && Objects.equals(before.note(), note) && (counted == null || ctx.userId().equals(before.countedById()));
            if (!retry) {
                throw conflict("stale_version");
            }
            return lineView(tenant, company, id, lineId);
        }
        if (sameNumber(before.counted(), counted) && !Objects.equals(before.note(), note)) {
            repo.setNote(tenant, lineId, note);   // only a remark: what was counted, and when, stays as it was
            return lineView(tenant, company, id, lineId);
        }
        if (counted == null) {
            repo.clearCounted(tenant, lineId, note);
        } else {
            repo.recordCounted(tenant, lineId, count.warehouseId(), ctx.userId(), counted, note);
        }
        LineView after = lineView(tenant, company, id, lineId);
        if (before.counted() != null) {   // the first entry stays on record, so nobody can quietly replace it
            audit.record("stock_count.recounted", "stock_count", id, companyId, AuditService.summary(
                    AuditService.details("counted", Decimals.atLeast(before.counted(), before.decimalPlaces()),
                            "expected", Decimals.atLeast(before.expected(), before.decimalPlaces())),
                    AuditService.details("number", count.number(), "sku", before.sku(), "lot", before.lotCode(), "counted", after.counted(),
                            "expected", after.expected())));
        }
        return after;
    }

    // ================= lifecycle =================

    @Transactional
    public CountView submit(UUID companyId, UUID id, SubmitRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.COUNT_RECORD);
        CompanyRef company = organization.companyRef(companyId);
        lockAt(ctx, companyId, id, r.version(), COUNTING);
        CountView count = view(ctx, company, id);
        if (count.counted() == 0) {
            throw conflict("count_empty");
        }
        if (count.counted() < count.lines() && !r.leaveUncounted()) {
            throw conflict("count_incomplete");
        }
        repo.submit(ctx.tenantId(), id, ctx.userId());
        audit.record("stock_count.submitted", "stock_count", id, companyId, AuditService.summary(null, AuditService.details(
                "number", count.number(), "counted", count.counted(), "leftUncounted", count.lines() - count.counted(),
                "different", count.different())));
        return view(ctx, company, id);
    }

    /** To be counted again: by an approver who doubts it, or by whoever submitted it too soon. */
    @Transactional
    public CountView sendBack(UUID companyId, UUID id, ReasonRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        CompanyRef company = organization.companyRef(companyId);
        Set<String> held = permissions.currentCodes();
        if (!held.contains(InventoryPermissions.COUNT_APPROVE) && !held.contains(InventoryPermissions.COUNT_RECORD)) {
            throw new AccessDeniedException("missing permission " + InventoryPermissions.COUNT_APPROVE);
        }
        Header count = lockAt(ctx, companyId, id, r.version(), SUBMITTED);
        if (!returnable(ctx, count, held)) {
            throw new AccessDeniedException("missing permission " + InventoryPermissions.COUNT_APPROVE);
        }
        String reason = r.reason().trim();
        repo.sendBack(ctx.tenantId(), id, ctx.userId(), reason);
        audit.record("stock_count.sent_back", "stock_count", id, companyId, AuditService.summary(null,
                AuditService.details("number", count.number(), "reason", reason)));
        return view(ctx, company, id);
    }

    @Transactional
    public CountView cancel(UUID companyId, UUID id, ReasonRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.COUNT_RECORD);
        CompanyRef company = organization.companyRef(companyId);
        Header count = lockAt(ctx, companyId, id, r.version(), COUNTING);
        String reason = r.reason().trim();
        repo.cancel(ctx.tenantId(), id, ctx.userId(), reason);
        audit.record("stock_count.cancelled", "stock_count", id, companyId, AuditService.summary(null,
                AuditService.details("number", count.number(), "reason", reason)));
        return view(ctx, company, id);
    }

    /** Corrects the stock by every difference, or changes nothing at all. */
    @Transactional
    public CountView approve(UUID companyId, UUID id, ApproveRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(InventoryPermissions.COUNT_APPROVE);
        CompanyRef company = organization.companyRef(companyId);
        Header count = lockAt(ctx, companyId, id, r.version(), SUBMITTED);
        boolean self = tookPart(ctx, count);
        if (self && !repo.settings(tenant, companyId).allowSelfCountApproval()) {
            throw conflict("self_count_approval");
        }

        Map<UUID, BigDecimal> costs = new HashMap<>();
        for (FoundCost c : r.costs() == null ? List.<FoundCost>of() : r.costs()) {
            if (costs.put(c.lineId(), ValuationService.checkedCost(c.unitCost())) != null) {
                throw bad("unknown_count_line");
            }
        }
        List<CountedDifference> differences = new ArrayList<>();
        for (Difference d : repo.differences(tenant, id)) {
            BigDecimal cost = costs.remove(d.lineId());
            if (cost != null && d.difference().signum() < 0) {
                throw bad("unit_cost_not_allowed");
            }
            differences.add(new CountedDifference(d.lineId(), d.productId(), d.lotId(), d.lotExpired(), d.difference(), cost,
                    d.valueEntryNo(), d.countedAt(), d.note() == null ? count.reason() : d.note()));
        }
        if (!costs.isEmpty()) {
            throw bad("unknown_count_line");
        }
        repo.approve(tenant, id, ctx.userId(), self);
        stock.postCount(company, count.warehouseId(), new DocumentSource("STOCK_COUNT", id, count.number()), differences);

        CountView posted = view(ctx, company, id);
        audit.record("stock_count.posted", "stock_count", id, companyId, AuditService.summary(null, AuditService.details(
                "number", posted.number(), "warehouse", posted.warehouseCode(), "counted", posted.counted(),
                "different", posted.different(), "selfApproved", self)));
        return posted;
    }

    // ================= rules =================

    /** A shared lock: many people may count at once, but nobody can submit the count under their hands. */
    private Header lockWhileCounting(RequestContext ctx, UUID companyId, UUID id) {
        if (!repo.lock(ctx.tenantId(), companyId, id, false)) {
            throw notFound();
        }
        Header count = repo.find(ctx.tenantId(), companyId, id).orElseThrow();
        requireStatus(count, COUNTING);
        return count;
    }

    private Header lockAt(RequestContext ctx, UUID companyId, UUID id, long version, String status) {
        if (!repo.lock(ctx.tenantId(), companyId, id, true)) {
            throw notFound();
        }
        Header count = repo.find(ctx.tenantId(), companyId, id).orElseThrow();
        if (count.version() != version) {
            throw conflict("stale_version");
        }
        requireStatus(count, status);
        return count;
    }

    private static void requireStatus(Header count, String status) {
        if (!status.equals(count.status())) {
            throw conflict("invalid_count_status");
        }
    }

    /** Whoever counted a line or submitted the count could hide a loss by approving it. Starting it is harmless. */
    private boolean tookPart(RequestContext ctx, Header count) {
        return ctx.userId().equals(count.submittedById()) || repo.countedAny(ctx.tenantId(), count.id(), ctx.userId());
    }

    private static boolean returnable(RequestContext ctx, Header count, Set<String> held) {
        return held.contains(InventoryPermissions.COUNT_APPROVE)
                || (held.contains(InventoryPermissions.COUNT_RECORD) && ctx.userId().equals(count.submittedById()));
    }

    private static BigDecimal checked(BigDecimal counted, Line line) {
        if (counted.signum() < 0 || counted.compareTo(StockService.MAX_QUANTITY) > 0) {
            throw bad("invalid_count");
        }
        if ("SERIAL".equals(line.tracking()) && counted.signum() != 0 && counted.compareTo(BigDecimal.ONE) != 0) {
            throw bad("invalid_serial_count");   // it is there, or it is not
        }
        if (counted.stripTrailingZeros().scale() > line.decimalPlaces()) {
            throw bad("too_many_decimals");
        }
        return counted;
    }

    // ================= views =================

    private CountView view(RequestContext ctx, CompanyRef company, UUID id) {
        UUID tenant = ctx.tenantId();
        Header c = repo.find(tenant, company.id(), id).orElseThrow(StockCountService::notFound);
        Totals t = repo.totals(tenant, id, decimals(company));
        Set<String> held = permissions.currentCodes();
        boolean submitted = SUBMITTED.equals(c.status());
        boolean approvable = submitted && held.contains(InventoryPermissions.COUNT_APPROVE)
                && (!tookPart(ctx, c) || repo.settings(tenant, company.id()).allowSelfCountApproval());
        return new CountView(c.id(), company.id(), c.number(), c.status(), c.warehouseId(), c.warehouseCode(), c.warehouseName(),
                c.categoryName(), c.reason(), t.lines(), t.counted(), t.different(), t.problems(), company.baseCurrency(),
                held.contains(InventoryPermissions.COST_READ) ? Decimals.money(t.value(), company.baseCurrency()) : null,
                c.createdAt(), c.createdBy(), c.submittedAt(), c.submittedBy(), c.approvedAt(), c.approvedBy(), c.selfApproved(),
                c.sentBackReason(), c.endReason(), approvable, submitted && returnable(ctx, c, held), c.version());
    }

    private LineView lineView(UUID tenant, CompanyRef company, UUID id, UUID lineId) {
        return repo.lineView(tenant, id, lineId, decimals(company), visibleCurrency(company));
    }

    private String visibleCurrency(CompanyRef company) {
        return permissions.currentCodes().contains(InventoryPermissions.COST_READ) ? company.baseCurrency() : null;
    }

    private static int decimals(CompanyRef company) {
        return Math.max(Decimals.currencyDecimals(company.baseCurrency()), 0);
    }

    // ================= helpers =================

    private static boolean sameNumber(BigDecimal a, BigDecimal b) {
        return a == null || b == null ? a == b : a.compareTo(b) == 0;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static BusinessRuleException bad(String code) {
        return new BusinessRuleException(HttpStatus.BAD_REQUEST, code);
    }

    private static BusinessRuleException conflict(String code) {
        return new BusinessRuleException(HttpStatus.CONFLICT, code);
    }

    private static BusinessRuleException notFound() {
        return new BusinessRuleException(HttpStatus.NOT_FOUND, "not_found");
    }
}
