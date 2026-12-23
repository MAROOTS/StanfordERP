package com.stanford.erp.procurement;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.inventory.StockService;
import com.stanford.erp.inventory.StockService.DocumentLine;
import com.stanford.erp.inventory.StockService.DocumentSource;
import com.stanford.erp.organization.OrganizationDtos.CompanyRef;
import com.stanford.erp.organization.OrganizationDtos.WarehouseRef;
import com.stanford.erp.organization.OrganizationService;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import com.stanford.erp.procurement.PurchaseOrderDtos.ApproveRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.EndRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderContent;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderCreateRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderLineRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderPage;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderSummary;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderUpdateRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderView;
import com.stanford.erp.procurement.PurchaseOrderDtos.ReceiptLineRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.ReceiptRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.ReceiptView;
import com.stanford.erp.procurement.PurchaseOrderDtos.SettingsRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.SettingsView;
import com.stanford.erp.procurement.PurchaseOrderDtos.WarehouseOption;
import com.stanford.erp.procurement.PurchaseOrderRepository.Existing;
import com.stanford.erp.procurement.PurchaseOrderRepository.Header;
import com.stanford.erp.procurement.PurchaseOrderRepository.Line;
import com.stanford.erp.procurement.PurchaseOrderRepository.NewLine;
import com.stanford.erp.procurement.SupplierDtos.SupplierView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lifecycle: DRAFT, APPROVED, PARTIALLY_RECEIVED, RECEIVED, CLOSED, or CANCELLED before anything arrives. Content can
 * change only in DRAFT. The database guards the same rules, so a bug here cannot break them.
 */
@Service
public class PurchaseOrderService {

    public record Posted<T>(T document, boolean replayed) {}

    private record Checked(UUID supplierId, UUID warehouseId, String currency, BigDecimal rate, LocalDate orderDate,
                           LocalDate expectedDate, String note, List<NewLine> lines) {}

    private static final Set<String> STATUSES =
            Set.of("DRAFT", "APPROVED", "PARTIALLY_RECEIVED", "RECEIVED", "CLOSED", "CANCELLED");
    private static final Set<String> OPEN = Set.of("APPROVED", "PARTIALLY_RECEIVED");
    private static final BigDecimal HUNDRED = new BigDecimal(100);
    private static final BigDecimal MAX_PRICE = new BigDecimal("999999999999");
    private static final BigDecimal MAX_RATE = new BigDecimal("999999999");
    private static final int COST_SCALE = 10;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGE = 100_000;

    private final PurchaseOrderRepository repo;
    private final SupplierRepository suppliers;
    private final StockService stock;
    private final OrganizationService organization;
    private final PermissionService permissions;
    private final AuditService audit;

    public PurchaseOrderService(PurchaseOrderRepository repo, SupplierRepository suppliers, StockService stock,
                                OrganizationService organization, PermissionService permissions, AuditService audit) {
        this.repo = repo;
        this.suppliers = suppliers;
        this.stock = stock;
        this.organization = organization;
        this.permissions = permissions;
        this.audit = audit;
    }

    // ================= settings =================

    @Transactional(readOnly = true)
    public SettingsView settings(UUID companyId) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(ProcurementPermissions.ORDER_READ);
        organization.requireCompany(companyId);
        return repo.settings(ctx.tenantId(), companyId);
    }

    /** Open orders keep the tolerance they were approved with. */
    @Transactional
    public SettingsView updateSettings(UUID companyId, SettingsRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(ProcurementPermissions.SETTINGS_MANAGE);
        organization.requireCompany(companyId);
        BigDecimal percent = decimal(r.overReceiptPercent(), HUNDRED, 2, "invalid_tolerance");
        SettingsView before = repo.settings(ctx.tenantId(), companyId);
        if (repo.saveSettings(ctx.tenantId(), companyId, ctx.userId(), r.allowSelfApproval(), percent, r.version()) == 0) {
            throw conflict("stale_version");
        }
        SettingsView after = repo.settings(ctx.tenantId(), companyId);
        audit.record("purchasing_settings.updated", "purchasing_settings", companyId, companyId,
                AuditService.summary(before, after));
        return after;
    }

    @Transactional(readOnly = true)
    public List<WarehouseOption> warehouses(UUID companyId) {
        permissions.require(ProcurementPermissions.ORDER_READ);
        organization.requireCompany(companyId);
        return organization.listActiveWarehouses(companyId).stream()
                .map(w -> new WarehouseOption(w.id(), w.code(), w.name())).toList();
    }

    // ================= reads =================

    @Transactional(readOnly = true)
    public OrderPage list(UUID companyId, String q, String status, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(ProcurementPermissions.ORDER_READ);
        organization.requireCompany(companyId);
        String filter = blankToNull(status);
        if (filter != null && !STATUSES.contains(filter)) {
            throw bad("invalid_status");
        }
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.min(Math.max(page, 0), MAX_PAGE);
        List<OrderSummary> rows = repo.list(ctx.tenantId(), companyId, q, filter, safeSize + 1, (long) safePage * safeSize);
        boolean hasMore = rows.size() > safeSize;
        return new OrderPage(hasMore ? List.copyOf(rows.subList(0, safeSize)) : rows, safePage, safeSize, hasMore);
    }

    @Transactional(readOnly = true)
    public OrderView get(UUID companyId, UUID id) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(ProcurementPermissions.ORDER_READ);
        return view(ctx, organization.companyRef(companyId), id);
    }

    // ================= drafting =================

    @Transactional
    public Posted<OrderView> create(UUID companyId, OrderCreateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(ProcurementPermissions.ORDER_MANAGE);
        CompanyRef company = organization.companyRef(companyId);

        String hash = fingerprint(companyId, r.content());
        Existing existing = repo.findOrderByKey(tenant, r.idempotencyKey()).orElse(null);
        if (existing != null) {
            requireSameRequest(existing, hash);
            return new Posted<>(view(ctx, company, existing.id()), true);
        }

        Checked c = check(tenant, company, r.content());
        String number = repo.nextNumber(tenant, companyId, "PO", today(company).getYear());
        UUID id = repo.insert(tenant, companyId, ctx.userId(), number, c.supplierId(), c.warehouseId(), c.currency(),
                c.rate(), c.orderDate(), c.expectedDate(), c.note(), r.idempotencyKey(), hash);
        repo.replaceLines(tenant, companyId, id, c.lines());
        OrderView created = view(ctx, company, id);
        audit.record("purchase_order.created", "purchase_order", id, companyId, AuditService.summary(null, brief(created)));
        return new Posted<>(created, false);
    }

    @Transactional
    public OrderView update(UUID companyId, UUID id, OrderUpdateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(ProcurementPermissions.ORDER_MANAGE);
        CompanyRef company = organization.companyRef(companyId);
        lockAt(ctx, company, id, r.version(), Set.of("DRAFT"));
        OrderView before = view(ctx, company, id);

        Checked c = check(ctx.tenantId(), company, r.content());
        repo.updateContent(ctx.tenantId(), id, ctx.userId(), c.supplierId(), c.warehouseId(), c.currency(), c.rate(),
                c.orderDate(), c.expectedDate(), c.note());
        repo.replaceLines(ctx.tenantId(), companyId, id, c.lines());
        OrderView after = view(ctx, company, id);
        audit.record("purchase_order.updated", "purchase_order", id, companyId,
                AuditService.summary(brief(before), brief(after)));
        return after;
    }

    private Checked check(UUID tenant, CompanyRef company, OrderContent r) {
        SupplierView supplier = suppliers.find(tenant, company.id(), r.supplierId()).orElseThrow(() -> bad("unknown_supplier"));
        requireActive(supplier);
        requireActiveWarehouse(company.id(), r.warehouseId());

        String currency = blankToNull(r.currency());
        if (currency == null) {
            currency = supplier.currency() == null ? company.baseCurrency() : supplier.currency();
        }
        currency = currency.toUpperCase(Locale.ROOT);
        if (Decimals.currencyDecimals(currency) < 0) {
            throw bad("invalid_currency");
        }
        BigDecimal rate = BigDecimal.ONE;
        if (!currency.equals(company.baseCurrency())) {
            if (r.exchangeRate() == null) {
                throw bad("exchange_rate_required");
            }
            rate = decimal(r.exchangeRate(), MAX_RATE, 10, "invalid_exchange_rate");
            if (rate.signum() == 0) {
                throw bad("invalid_exchange_rate");
            }
        }
        LocalDate orderDate = r.orderDate() == null ? today(company) : r.orderDate();
        if (r.expectedDate() != null && r.expectedDate().isBefore(orderDate)) {
            throw bad("invalid_expected_date");
        }

        List<NewLine> lines = new ArrayList<>();
        for (OrderLineRequest l : r.lines()) {
            BigDecimal quantity = stock.checkReceivable(company.id(), l.productId(), l.quantity());
            BigDecimal price = decimal(l.unitPrice(), MAX_PRICE, 6, "invalid_price");
            BigDecimal tax = decimal(l.taxPercent(), HUNDRED, 4, "invalid_tax");
            BigDecimal net = Decimals.round(quantity.multiply(price), currency);
            lines.add(new NewLine(l.productId(), blankToNull(l.description()), quantity, price, tax, net,
                    Decimals.round(net.multiply(tax).divide(HUNDRED), currency)));
        }
        return new Checked(supplier.id(), r.warehouseId(), currency, rate, orderDate, r.expectedDate(),
                blankToNull(r.note()), lines);
    }

    // ================= lifecycle =================

    @Transactional
    public OrderView approve(UUID companyId, UUID id, ApproveRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(ProcurementPermissions.ORDER_APPROVE);
        CompanyRef company = organization.companyRef(companyId);
        Header order = lockAt(ctx, company, id, r.version(), Set.of("DRAFT"));
        SettingsView settings = repo.settings(tenant, companyId);

        boolean self = preparedBy(order, ctx.userId());
        if (self && !settings.allowSelfApproval()) {
            throw conflict("self_approval");
        }
        requireActive(suppliers.find(tenant, companyId, order.supplierId()).orElseThrow());

        // The tolerance is fixed now, on each line, where a database constraint can enforce it.
        BigDecimal factor = BigDecimal.ONE.add(new BigDecimal(settings.overReceiptPercent()).divide(HUNDRED));
        for (Line line : repo.lines(tenant, id)) {
            repo.setMaxReceivable(tenant, line.id(),
                    line.quantity().multiply(factor).setScale(line.decimalPlaces(), RoundingMode.DOWN));
        }
        repo.approve(tenant, id, ctx.userId(), self);
        OrderView after = view(ctx, company, id);
        audit.record("purchase_order.approved", "purchase_order", id, companyId, AuditService.summary(null,
                AuditService.details("number", after.number(), "supplier", after.supplierCode(), "total", after.total(),
                        "currency", after.currency(), "selfApproved", self)));
        return after;
    }

    /** Only before anything has arrived. */
    @Transactional
    public OrderView cancel(UUID companyId, UUID id, EndRequest r) {
        return end(companyId, id, r, Set.of("DRAFT", "APPROVED"), "CANCELLED", "purchase_order.cancelled");
    }

    /** Nothing more is expected, even if some lines came up short. */
    @Transactional
    public OrderView close(UUID companyId, UUID id, EndRequest r) {
        return end(companyId, id, r, Set.of("PARTIALLY_RECEIVED", "RECEIVED"), "CLOSED", "purchase_order.closed");
    }

    private OrderView end(UUID companyId, UUID id, EndRequest r, Set<String> from, String to, String event) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(ProcurementPermissions.ORDER_MANAGE);
        CompanyRef company = organization.companyRef(companyId);
        Header order = lockAt(ctx, company, id, r.version(), from);
        repo.setStatus(ctx.tenantId(), id, ctx.userId(), to, r.reason().trim());
        audit.record(event, "purchase_order", id, companyId, AuditService.summary(
                AuditService.details("status", order.status()),
                AuditService.details("number", order.number(), "status", to, "reason", r.reason().trim())));
        return view(ctx, company, id);
    }

    // ================= receiving =================

    @Transactional
    public Posted<ReceiptView> receive(UUID companyId, UUID orderId, ReceiptRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(ProcurementPermissions.RECEIPT_POST);
        CompanyRef company = organization.companyRef(companyId);
        if (!repo.lock(tenant, companyId, orderId)) {
            throw notFound();
        }

        // After the lock, so a retry racing the original waits for it and then finds it.
        String hash = fingerprint(orderId, r);
        Existing existing = repo.findReceiptByKey(tenant, r.idempotencyKey()).orElse(null);
        if (existing != null) {
            requireSameRequest(existing, hash);
            return new Posted<>(receipt(tenant, orderId, existing.id()), true);
        }

        Header order = repo.find(tenant, companyId, orderId).orElseThrow();
        requireStatus(order, OPEN);
        requireActiveWarehouse(companyId, r.warehouseId());
        Map<UUID, Line> lines = repo.lines(tenant, orderId).stream().collect(Collectors.toMap(Line::id, Function.identity()));

        String number = repo.nextNumber(tenant, companyId, "GRN", today(company).getYear());
        Instant receivedAt = r.receivedAt() == null ? Instant.now() : r.receivedAt();
        UUID receiptId = repo.insertReceipt(tenant, companyId, ctx.userId(), number, orderId, r.warehouseId(), receivedAt,
                blankToNull(r.deliveryNote()), blankToNull(r.note()), r.idempotencyKey(), hash);

        List<DocumentLine> movements = new ArrayList<>();
        for (ReceiptLineRequest requested : r.lines()) {
            Line line = lines.remove(requested.orderLineId());   // removed, so naming a line twice is refused
            if (line == null) {
                throw bad("unknown_order_line");
            }
            BigDecimal quantity = stock.checkReceivable(companyId, line.productId(), requested.quantity());
            if (line.received().add(quantity).compareTo(line.maxReceivable()) > 0) {
                throw conflict("over_receipt");
            }
            BigDecimal unitCost = line.unitPrice().multiply(order.exchangeRate()).setScale(COST_SCALE, RoundingMode.HALF_UP);
            UUID lineId = repo.insertReceiptLine(tenant, companyId, orderId, receiptId, line.id(), quantity, unitCost);
            repo.addReceived(tenant, line.id(), quantity);
            movements.add(new DocumentLine(lineId, line.productId(), quantity, unitCost));
        }
        stock.receiveForDocument(companyId, r.warehouseId(), new DocumentSource("GOODS_RECEIPT", receiptId, number),
                receivedAt, movements);

        boolean complete = repo.lines(tenant, orderId).stream().allMatch(l -> l.received().compareTo(l.quantity()) >= 0);
        repo.setStatus(tenant, orderId, ctx.userId(), complete ? "RECEIVED" : "PARTIALLY_RECEIVED", null);

        ReceiptView receipt = receipt(tenant, orderId, receiptId);
        audit.record("goods_receipt.posted", "goods_receipt", receiptId, companyId, AuditService.summary(null,
                AuditService.details("number", number, "order", order.number(), "warehouse", receipt.warehouseCode(),
                        "deliveryNote", receipt.deliveryNote(), "lines", receipt.lines().stream()
                                .map(l -> AuditService.details("sku", l.sku(), "quantity", l.quantity())).toList())));
        return new Posted<>(receipt, false);
    }

    private ReceiptView receipt(UUID tenant, UUID orderId, UUID receiptId) {
        return repo.receipts(tenant, orderId).stream().filter(x -> x.id().equals(receiptId)).findFirst().orElseThrow();
    }

    // ================= rules =================

    /** Locks the order, then insists it is still the version the caller saw and in a state that allows the change. */
    private Header lockAt(RequestContext ctx, CompanyRef company, UUID id, long version, Set<String> allowed) {
        if (!repo.lock(ctx.tenantId(), company.id(), id)) {
            throw notFound();
        }
        Header order = repo.find(ctx.tenantId(), company.id(), id).orElseThrow();
        if (order.version() != version) {
            throw conflict("stale_version");
        }
        requireStatus(order, allowed);
        return order;
    }

    private static void requireStatus(Header order, Set<String> allowed) {
        if (!allowed.contains(order.status())) {
            throw conflict("invalid_order_status");
        }
    }

    /** Editing counts as preparing: otherwise an approver could rewrite someone's draft and then approve it. */
    private static boolean preparedBy(Header order, UUID userId) {
        return userId.equals(order.createdById()) || userId.equals(order.editedById());
    }

    private static void requireActive(SupplierView supplier) {
        if (!"ACTIVE".equals(supplier.status())) {
            throw bad("supplier_archived");
        }
    }

    private void requireActiveWarehouse(UUID companyId, UUID warehouseId) {
        WarehouseRef w = organization.findWarehouse(warehouseId)
                .filter(x -> x.companyId().equals(companyId)).orElseThrow(() -> bad("unknown_warehouse"));
        if (!"ACTIVE".equals(w.status())) {
            throw bad("warehouse_archived");
        }
    }

    /** Zero up to max, with at most this many decimals. */
    private static BigDecimal decimal(BigDecimal value, BigDecimal max, int decimals, String error) {
        if (value.signum() < 0 || value.compareTo(max) > 0 || value.stripTrailingZeros().scale() > decimals) {
            throw bad(error);
        }
        return value;
    }

    private static LocalDate today(CompanyRef company) {
        return LocalDate.now(ZoneId.of(company.timezone()));
    }

    // ================= idempotency =================

    private static void requireSameRequest(Existing existing, String hash) {
        if (!existing.requestHash().equals(hash)) {
            throw conflict("idempotency_conflict");
        }
    }

    private static String fingerprint(UUID companyId, OrderContent r) {
        List<Object> parts = new ArrayList<>();
        parts.add(List.of(companyId, r.supplierId(), r.warehouseId()));
        parts.add(text(r.currency()));
        parts.add(number(r.exchangeRate()));
        parts.add(text(r.orderDate()));
        parts.add(text(r.expectedDate()));
        parts.add(text(r.note()));
        for (OrderLineRequest l : r.lines()) {
            parts.add(List.of(l.productId(), text(l.description()), number(l.quantity()), number(l.unitPrice()),
                    number(l.taxPercent())));
        }
        return sha256(parts);
    }

    private static String fingerprint(UUID orderId, ReceiptRequest r) {
        List<Object> parts = new ArrayList<>();
        parts.add(List.of(orderId, r.warehouseId()));
        parts.add(text(r.receivedAt()));
        parts.add(text(r.deliveryNote()));
        parts.add(text(r.note()));
        for (ReceiptLineRequest l : r.lines()) {
            parts.add(List.of(l.orderLineId(), number(l.quantity())));
        }
        return sha256(parts);
    }

    /** Length-prefixed, so no text can imitate the boundary between two fields. */
    private static String text(Object value) {
        return value == null ? "-" : value.toString().length() + ":" + value;
    }

    /** 5 and 5.00 are the same request. */
    private static String number(BigDecimal value) {
        return value == null ? "-" : value.stripTrailingZeros().toString();
    }

    private static String sha256(List<Object> parts) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(parts.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ================= views =================

    private OrderView view(RequestContext ctx, CompanyRef company, UUID id) {
        UUID tenant = ctx.tenantId();
        Header o = repo.find(tenant, company.id(), id).orElseThrow(PurchaseOrderService::notFound);
        List<Line> lines = repo.lines(tenant, id);
        BigDecimal net = lines.stream().map(Line::netAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal tax = lines.stream().map(Line::taxAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal total = net.add(tax);
        boolean approvable = "DRAFT".equals(o.status())
                && permissions.currentCodes().contains(ProcurementPermissions.ORDER_APPROVE)
                && (!preparedBy(o, ctx.userId()) || repo.settings(tenant, company.id()).allowSelfApproval());
        return new OrderView(o.id(), company.id(), o.number(), o.status(), o.supplierId(), o.supplierCode(),
                o.supplierName(), o.warehouseId(), o.warehouseCode(), o.warehouseName(), o.currency(),
                Decimals.plain(o.exchangeRate()), company.baseCurrency(), o.orderDate(), o.expectedDate(), o.note(),
                Decimals.money(net, o.currency()), Decimals.money(tax, o.currency()), Decimals.money(total, o.currency()),
                Decimals.money(Decimals.round(total.multiply(o.exchangeRate()), company.baseCurrency()), company.baseCurrency()),
                o.createdAt(), o.createdBy(), o.approvedBy(), o.approvedAt(), o.selfApproved(), o.endReason(), approvable,
                o.version(), lines.stream().map(l -> PurchaseOrderRepository.view(l, o.currency())).toList(),
                repo.receipts(tenant, id));
    }

    /** What the audit trail keeps of an order's content. */
    private static Map<String, Object> brief(OrderView o) {
        return AuditService.details("number", o.number(), "supplier", o.supplierCode(), "warehouse", o.warehouseCode(),
                "currency", o.currency(), "exchangeRate", o.exchangeRate(), "orderDate", o.orderDate(),
                "expectedDate", o.expectedDate(), "note", o.note(), "total", o.total(),
                "lines", o.lines().stream().map(l -> AuditService.details("sku", l.sku(), "quantity", l.quantity(),
                        "unitPrice", l.unitPrice(), "taxPercent", l.taxPercent())).toList());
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
