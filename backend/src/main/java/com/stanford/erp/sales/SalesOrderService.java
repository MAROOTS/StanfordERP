package com.stanford.erp.sales;

import static com.stanford.erp.platform.document.PartyFields.blankToNull;
import static com.stanford.erp.platform.document.RequestFingerprint.number;
import static com.stanford.erp.platform.document.RequestFingerprint.text;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.inventory.LotDtos.LotChoice;
import com.stanford.erp.inventory.LotDtos.LotQuantity;
import com.stanford.erp.inventory.LotService;
import com.stanford.erp.inventory.StockService;
import com.stanford.erp.inventory.StockService.DocumentSource;
import com.stanford.erp.inventory.StockService.ReservationRequest;
import com.stanford.erp.inventory.StockService.ReservedShipmentLine;
import com.stanford.erp.organization.OrganizationDtos.CompanyRef;
import com.stanford.erp.organization.OrganizationDtos.WarehouseRef;
import com.stanford.erp.organization.OrganizationService;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.document.Decimals;
import com.stanford.erp.platform.document.DocumentNumbers;
import com.stanford.erp.platform.document.ExchangeTerms;
import com.stanford.erp.platform.document.LineAmounts;
import com.stanford.erp.platform.document.RequestFingerprint;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import com.stanford.erp.sales.CustomerDtos.CustomerView;
import com.stanford.erp.sales.CustomerDtos.Page;
import com.stanford.erp.sales.SalesOrderDtos.EndRequest;
import com.stanford.erp.sales.SalesOrderDtos.OrderContent;
import com.stanford.erp.sales.SalesOrderDtos.OrderCreateRequest;
import com.stanford.erp.sales.SalesOrderDtos.OrderLineRequest;
import com.stanford.erp.sales.SalesOrderDtos.OrderLineView;
import com.stanford.erp.sales.SalesOrderDtos.OrderSummary;
import com.stanford.erp.sales.SalesOrderDtos.OrderUpdateRequest;
import com.stanford.erp.sales.SalesOrderDtos.OrderView;
import com.stanford.erp.sales.SalesOrderDtos.QuoteRequest;
import com.stanford.erp.sales.SalesOrderDtos.ShipmentLineRequest;
import com.stanford.erp.sales.SalesOrderDtos.ShipmentRequest;
import com.stanford.erp.sales.SalesOrderDtos.ShipmentView;
import com.stanford.erp.sales.SalesOrderDtos.VersionRequest;
import com.stanford.erp.sales.SalesOrderDtos.WarehouseOption;
import com.stanford.erp.sales.SalesOrderRepository.Content;
import com.stanford.erp.sales.SalesOrderRepository.Existing;
import com.stanford.erp.sales.SalesOrderRepository.Header;
import com.stanford.erp.sales.SalesOrderRepository.Line;
import com.stanford.erp.sales.SalesOrderRepository.NewLine;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lifecycle: DRAFT, optionally QUOTED, CONFIRMED, PARTIALLY_SHIPPED, SHIPPED; CANCELLED before anything ships, or
 * CLOSED when the rest will not. Confirming promises stock: what is free is reserved, the rest is backordered.
 */
@Service
public class SalesOrderService {

    public record Posted<T>(T document, boolean replayed) {}

    private static final Set<String> STATUSES =
            Set.of("DRAFT", "QUOTED", "CONFIRMED", "PARTIALLY_SHIPPED", "SHIPPED", "CLOSED", "CANCELLED");
    private static final Set<String> OPEN = Set.of("CONFIRMED", "PARTIALLY_SHIPPED");

    private final SalesOrderRepository repo;
    private final CustomerRepository customers;
    private final DocumentNumbers numbers;
    private final StockService stock;
    private final LotService lots;
    private final OrganizationService organization;
    private final PermissionService permissions;
    private final AuditService audit;

    public SalesOrderService(SalesOrderRepository repo, CustomerRepository customers, DocumentNumbers numbers,
                             StockService stock, LotService lots, OrganizationService organization,
                             PermissionService permissions, AuditService audit) {
        this.repo = repo;
        this.customers = customers;
        this.numbers = numbers;
        this.stock = stock;
        this.lots = lots;
        this.organization = organization;
        this.permissions = permissions;
        this.audit = audit;
    }

    // ================= reads =================

    @Transactional(readOnly = true)
    public List<WarehouseOption> warehouses(UUID companyId) {
        permissions.require(SalesPermissions.ORDER_READ);
        organization.requireCompany(companyId);
        return organization.listActiveWarehouses(companyId).stream()
                .map(w -> new WarehouseOption(w.id(), w.code(), w.name())).toList();
    }

    @Transactional(readOnly = true)
    public Page<OrderSummary> list(UUID companyId, String q, String status, boolean backordered, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(SalesPermissions.ORDER_READ);
        organization.requireCompany(companyId);
        String filter = blankToNull(status);
        if (filter != null && !STATUSES.contains(filter)) {
            throw bad("invalid_status");
        }
        int safeSize = Math.min(Math.max(size, 1), CustomerService.MAX_PAGE_SIZE);
        int safePage = Math.min(Math.max(page, 0), CustomerService.MAX_PAGE);
        return Page.of(repo.list(ctx.tenantId(), companyId, q, filter, backordered, safeSize + 1, (long) safePage * safeSize),
                safePage, safeSize);
    }

    @Transactional(readOnly = true)
    public OrderView get(UUID companyId, UUID id) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(SalesPermissions.ORDER_READ);
        return view(ctx.tenantId(), organization.companyRef(companyId), id);
    }

    // ================= drafting =================

    @Transactional
    public Posted<OrderView> create(UUID companyId, OrderCreateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(SalesPermissions.ORDER_MANAGE);
        CompanyRef company = organization.companyRef(companyId);

        String hash = fingerprint(companyId, r.content());
        Existing existing = repo.findOrderByKey(tenant, r.idempotencyKey()).orElse(null);
        if (existing != null) {
            RequestFingerprint.requireSame(existing.requestHash(), hash);
            return new Posted<>(view(tenant, company, existing.id()), true);
        }
        Content content = check(tenant, company, r.content());
        String number = numbers.next(tenant, companyId, "SO", company.today().getYear());
        UUID id = repo.insert(tenant, companyId, ctx.userId(), number, content, r.idempotencyKey(), hash);
        OrderView created = view(tenant, company, id);
        audit.record("sales_order.created", "sales_order", id, companyId, AuditService.summary(null, brief(created)));
        return new Posted<>(created, false);
    }

    @Transactional
    public OrderView update(UUID companyId, UUID id, OrderUpdateRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(SalesPermissions.ORDER_MANAGE);
        CompanyRef company = organization.companyRef(companyId);
        lockAt(ctx, companyId, id, r.version(), Set.of("DRAFT"));
        OrderView before = view(ctx.tenantId(), company, id);
        repo.updateContent(ctx.tenantId(), companyId, id, ctx.userId(), check(ctx.tenantId(), company, r.content()));
        OrderView after = view(ctx.tenantId(), company, id);
        audit.record("sales_order.updated", "sales_order", id, companyId, AuditService.summary(brief(before), brief(after)));
        return after;
    }

    private Content check(UUID tenant, CompanyRef company, OrderContent r) {
        CustomerView customer = customers.find(tenant, company.id(), r.customerId()).orElseThrow(() -> bad("unknown_customer"));
        requireActive(customer);
        WarehouseRef warehouse = organization.findWarehouse(r.warehouseId())
                .filter(w -> w.companyId().equals(company.id())).orElseThrow(() -> bad("unknown_warehouse"));
        if (!"ACTIVE".equals(warehouse.status())) {
            throw bad("warehouse_archived");
        }
        ExchangeTerms terms = ExchangeTerms.resolve(r.currency(), customer.currency(), company.baseCurrency(), r.exchangeRate());
        LocalDate orderDate = r.orderDate() == null ? company.today() : r.orderDate();
        if (r.requestedDate() != null && r.requestedDate().isBefore(orderDate)) {
            throw bad("invalid_requested_date");
        }
        List<NewLine> lines = new ArrayList<>();
        for (OrderLineRequest l : r.lines()) {
            BigDecimal quantity = stock.checkOrderable(company.id(), l.productId(), l.quantity());
            BigDecimal price = l.unitPrice() != null ? l.unitPrice() : listPrice(tenant, customer, terms, l.productId());
            lines.add(new NewLine(l.productId(), blankToNull(l.description()), quantity,
                    LineAmounts.of(quantity, price, l.taxPercent(), terms.currency())));
        }
        String address = blankToNull(r.deliveryAddress());
        if (address == null) {
            address = customer.deliveryAddress() != null ? customer.deliveryAddress() : customer.billingAddress();
        }
        return new Content(customer.id(), warehouse.id(), terms, orderDate, r.requestedDate(),
                blankToNull(r.customerReference()), address, blankToNull(r.note()), lines);
    }

    private BigDecimal listPrice(UUID tenant, CustomerView customer, ExchangeTerms terms, UUID productId) {
        if (customer.priceListId() == null || !customer.currency().equals(terms.currency())) {
            throw bad("price_required");
        }
        return customers.price(tenant, customer.priceListId(), productId).orElseThrow(() -> bad("price_required"));
    }

    // ================= quotation =================

    @Transactional
    public OrderView quote(UUID companyId, UUID id, QuoteRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(SalesPermissions.ORDER_MANAGE);
        CompanyRef company = organization.companyRef(companyId);
        Header order = lockAt(ctx, companyId, id, r.version(), Set.of("DRAFT"));
        if (r.validUntil().isBefore(company.today())) {
            throw bad("invalid_valid_until");
        }
        String number = numbers.next(ctx.tenantId(), companyId, "QT", company.today().getYear());
        repo.setQuote(ctx.tenantId(), id, ctx.userId(), "QUOTED", number, r.validUntil());
        OrderView after = view(ctx.tenantId(), company, id);
        audit.record("sales_order.quoted", "sales_order", id, companyId, AuditService.summary(null, AuditService.details(
                "number", order.number(), "quote", number, "validUntil", r.validUntil(), "total", after.total(),
                "currency", after.currency())));
        return after;
    }

    /** Back to a draft so it can change. Quoting it again gives a new quotation number. */
    @Transactional
    public OrderView revise(UUID companyId, UUID id, VersionRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(SalesPermissions.ORDER_MANAGE);
        CompanyRef company = organization.companyRef(companyId);
        Header order = lockAt(ctx, companyId, id, r.version(), Set.of("QUOTED"));
        repo.setQuote(ctx.tenantId(), id, ctx.userId(), "DRAFT", null, null);
        audit.record("sales_order.quote_withdrawn", "sales_order", id, companyId, AuditService.summary(
                AuditService.details("number", order.number(), "quote", order.quoteNumber()), null));
        return view(ctx.tenantId(), company, id);
    }

    // ================= promise =================

    @Transactional
    public OrderView confirm(UUID companyId, UUID id, VersionRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(SalesPermissions.ORDER_MANAGE);
        CompanyRef company = organization.companyRef(companyId);
        Header order = lockAt(ctx, companyId, id, r.version(), Set.of("DRAFT", "QUOTED"));
        if ("QUOTED".equals(order.status()) && order.validUntil().isBefore(company.today())) {
            throw conflict("quote_expired");
        }
        requireActive(customers.find(tenant, companyId, order.customerId()).orElseThrow());
        repo.confirm(tenant, id, ctx.userId());
        hold(tenant, companyId, order);
        OrderView after = view(tenant, company, id);
        audit.record("sales_order.confirmed", "sales_order", id, companyId, AuditService.summary(null,
                AuditService.details("number", after.number(), "customer", after.customerCode(), "total", after.total(),
                        "currency", after.currency(), "lines", coverage(after))));
        return after;
    }

    /** Tries again for whatever is backordered, for example after a delivery. Safe to repeat. */
    @Transactional
    public OrderView reserve(UUID companyId, UUID id) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(SalesPermissions.ORDER_MANAGE);
        CompanyRef company = organization.companyRef(companyId);
        if (!repo.lock(tenant, companyId, id)) {
            throw notFound();
        }
        Header order = repo.find(tenant, companyId, id).orElseThrow();
        requireStatus(order, OPEN);
        OrderView before = view(tenant, company, id);
        hold(tenant, companyId, order);
        OrderView after = view(tenant, company, id);
        if (!coverage(before).equals(coverage(after))) {
            audit.record("sales_order.reserved", "sales_order", id, companyId,
                    AuditService.summary(coverage(before), coverage(after)));
        }
        return after;
    }

    private void hold(UUID tenant, UUID companyId, Header order) {
        List<ReservationRequest> wanted = repo.lines(tenant, order.id()).stream()
                .filter(l -> l.uncovered().signum() > 0)
                .map(l -> new ReservationRequest(l.id(), l.productId(), l.uncovered())).toList();
        stock.reserveForDocument(companyId, order.warehouseId(), SalesOrderRepository.SOURCE, order.id(), wanted);
    }

    /** Only before anything has shipped. */
    @Transactional
    public OrderView cancel(UUID companyId, UUID id, EndRequest r) {
        return end(companyId, id, r, Set.of("DRAFT", "QUOTED", "CONFIRMED"), "CANCELLED", "sales_order.cancelled");
    }

    /** The rest will not be shipped. */
    @Transactional
    public OrderView close(UUID companyId, UUID id, EndRequest r) {
        return end(companyId, id, r, Set.of("PARTIALLY_SHIPPED"), "CLOSED", "sales_order.closed");
    }

    private OrderView end(UUID companyId, UUID id, EndRequest r, Set<String> from, String to, String event) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(SalesPermissions.ORDER_MANAGE);
        CompanyRef company = organization.companyRef(companyId);
        Header order = lockAt(ctx, companyId, id, r.version(), from);
        stock.releaseForDocument(companyId, SalesOrderRepository.SOURCE, id);
        repo.end(ctx.tenantId(), id, ctx.userId(), to, r.reason().trim());
        audit.record(event, "sales_order", id, companyId, AuditService.summary(
                AuditService.details("status", order.status()),
                AuditService.details("number", order.number(), "status", to, "reason", r.reason().trim())));
        return view(ctx.tenantId(), company, id);
    }

    // ================= shipping =================

    /** What can go on a shipment of this line, in the order in which it should leave. */
    @Transactional(readOnly = true)
    public List<LotChoice> shippableLots(UUID companyId, UUID orderId, UUID lineId) {
        UUID tenant = ContextHolder.requireTenant().tenantId();
        permissions.require(SalesPermissions.SHIPMENT_POST);
        organization.requireCompany(companyId);
        Header order = repo.find(tenant, companyId, orderId).orElseThrow(SalesOrderService::notFound);
        Line line = repo.lines(tenant, orderId).stream().filter(l -> l.id().equals(lineId)).findFirst().orElseThrow(SalesOrderService::notFound);
        return lots.shippable(companyId, order.warehouseId(), line.productId());
    }

    @Transactional
    public Posted<ShipmentView> ship(UUID companyId, UUID orderId, ShipmentRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(SalesPermissions.SHIPMENT_POST);
        CompanyRef company = organization.companyRef(companyId);
        if (!repo.lock(tenant, companyId, orderId)) {
            throw notFound();
        }

        // After the lock, so a retry racing the original waits for it and then finds it.
        String hash = fingerprint(orderId, r);
        Existing existing = repo.findShipmentByKey(tenant, r.idempotencyKey()).orElse(null);
        if (existing != null) {
            RequestFingerprint.requireSame(existing.requestHash(), hash);
            return new Posted<>(shipment(tenant, orderId, existing.id()), true);
        }

        Header order = repo.find(tenant, companyId, orderId).orElseThrow();
        requireStatus(order, OPEN);
        Map<UUID, Line> lines = repo.lines(tenant, orderId).stream().collect(Collectors.toMap(Line::id, Function.identity()));
        String number = numbers.next(tenant, companyId, "SHP", company.today().getYear());
        Instant shippedAt = r.shippedAt() == null ? Instant.now() : r.shippedAt();
        UUID shipmentId = repo.insertShipment(tenant, companyId, ctx.userId(), number, orderId, order.warehouseId(),
                shippedAt, blankToNull(r.carrier()), blankToNull(r.trackingNumber()), blankToNull(r.note()),
                r.idempotencyKey(), hash);

        List<ReservedShipmentLine> movements = new ArrayList<>();
        for (ShipmentLineRequest requested : r.lines()) {
            Line line = lines.remove(requested.orderLineId());   // removed, so naming a line twice is refused
            if (line == null) {
                throw bad("unknown_order_line");
            }
            BigDecimal quantity = stock.checkIssuable(companyId, line.productId(), requested.quantity());
            if (quantity.compareTo(line.reserved()) > 0) {
                throw conflict("not_reserved");
            }
            UUID lineId = repo.insertShipmentLine(tenant, companyId, orderId, shipmentId, line.id(), quantity);
            movements.add(new ReservedShipmentLine(lineId, line.id(), line.productId(), quantity, requested.lots()));
        }
        stock.shipReserved(companyId, order.warehouseId(), new DocumentSource("SHIPMENT", shipmentId, number),
                SalesOrderRepository.SOURCE, shippedAt, movements);
        repo.setShippingStatus(tenant, orderId, ctx.userId());

        ShipmentView shipment = shipment(tenant, orderId, shipmentId);
        audit.record("shipment.posted", "shipment", shipmentId, companyId, AuditService.summary(null,
                AuditService.details("number", number, "order", order.number(), "customer", order.customerCode(),
                        "lines", shipment.lines().stream()
                                .map(l -> AuditService.details("sku", l.sku(), "quantity", l.quantity(), "lots",
                                        l.lots().isEmpty() ? null : l.lots().stream().map(LotQuantity::code).toList())).toList())));
        return new Posted<>(shipment, false);
    }

    private ShipmentView shipment(UUID tenant, UUID orderId, UUID shipmentId) {
        return repo.shipments(tenant, orderId).stream().filter(x -> x.id().equals(shipmentId)).findFirst().orElseThrow();
    }

    // ================= rules =================

    /** Locks the order, then insists it is still the version the caller saw and in a state that allows the change. */
    private Header lockAt(RequestContext ctx, UUID companyId, UUID id, long version, Set<String> allowed) {
        if (!repo.lock(ctx.tenantId(), companyId, id)) {
            throw notFound();
        }
        Header order = repo.find(ctx.tenantId(), companyId, id).orElseThrow();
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

    private static void requireActive(CustomerView customer) {
        if (!"ACTIVE".equals(customer.status())) {
            throw bad("customer_archived");
        }
    }

    // ================= idempotency =================

    private static String fingerprint(UUID companyId, OrderContent r) {
        List<Object> parts = new ArrayList<>(List.of(companyId, r.customerId(), r.warehouseId(), text(r.currency()),
                number(r.exchangeRate()), text(r.orderDate()), text(r.requestedDate()), text(r.customerReference())));
        parts.addAll(List.of(text(r.deliveryAddress()), text(r.note())));
        for (OrderLineRequest l : r.lines()) {
            parts.add(List.of(l.productId(), text(l.description()), number(l.quantity()), number(l.unitPrice()),
                    number(l.taxPercent())));
        }
        return RequestFingerprint.of(parts);
    }

    private static String fingerprint(UUID orderId, ShipmentRequest r) {
        List<Object> parts = new ArrayList<>(List.of(orderId, text(r.shippedAt()), text(r.carrier()),
                text(r.trackingNumber()), text(r.note())));
        for (ShipmentLineRequest l : r.lines()) {
            parts.add(List.of(l.orderLineId(), number(l.quantity())));
            if (l.lots() != null && !l.lots().isEmpty()) {
                parts.add(LotService.fingerprint(l.lots()));
            }
        }
        return RequestFingerprint.of(parts);
    }

    // ================= views =================

    private OrderView view(UUID tenant, CompanyRef company, UUID id) {
        Header o = repo.find(tenant, company.id(), id).orElseThrow(SalesOrderService::notFound);
        List<Line> lines = repo.lines(tenant, id);
        BigDecimal net = lines.stream().map(Line::netAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal tax = lines.stream().map(Line::taxAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal total = net.add(tax);
        boolean open = OPEN.contains(o.status());
        return new OrderView(o.id(), company.id(), o.number(), o.status(), o.customerId(), o.customerCode(),
                o.customerName(), o.warehouseId(), o.warehouseCode(), o.warehouseName(), o.currency(),
                Decimals.plain(o.exchangeRate()), company.baseCurrency(), o.orderDate(), o.requestedDate(),
                o.customerReference(), o.deliveryAddress(), o.note(), o.quoteNumber(), o.validUntil(),
                Decimals.money(net, o.currency()), Decimals.money(tax, o.currency()), Decimals.money(total, o.currency()),
                Decimals.money(Decimals.round(total.multiply(o.exchangeRate()), company.baseCurrency()), company.baseCurrency()),
                o.createdAt(), o.createdBy(), o.confirmedBy(), o.confirmedAt(), o.endReason(), o.version(),
                lines.stream().map(l -> view(l, o.currency(), open)).toList(), repo.shipments(tenant, id));
    }

    private static OrderLineView view(Line l, String currency, boolean open) {
        int d = l.decimalPlaces();
        return new OrderLineView(l.id(), l.lineNo(), l.productId(), l.sku(), l.productName(), l.tracking(), l.baseUomId(),
                l.uomCode(), d, l.description(), Decimals.atLeast(l.quantity(), d), Decimals.money(l.unitPrice(), currency),
                Decimals.plain(l.taxPercent()), Decimals.money(l.netAmount(), currency),
                Decimals.money(l.taxAmount(), currency), Decimals.atLeast(l.shipped(), d), Decimals.atLeast(l.reserved(), d),
                Decimals.atLeast(open ? l.uncovered() : BigDecimal.ZERO, d), Decimals.atLeast(l.available(), d));
    }

    /** What the audit trail keeps of an order's content. */
    private static Map<String, Object> brief(OrderView o) {
        return AuditService.details("number", o.number(), "customer", o.customerCode(), "warehouse", o.warehouseCode(),
                "currency", o.currency(), "exchangeRate", o.exchangeRate(), "orderDate", o.orderDate(),
                "requestedDate", o.requestedDate(), "customerReference", o.customerReference(), "note", o.note(),
                "total", o.total(), "lines", o.lines().stream().map(l -> AuditService.details("sku", l.sku(),
                        "quantity", l.quantity(), "unitPrice", l.unitPrice(), "taxPercent", l.taxPercent())).toList());
    }

    private static List<Map<String, Object>> coverage(OrderView o) {
        return o.lines().stream().map(l -> AuditService.details("sku", l.sku(), "quantity", l.quantity(),
                "reserved", l.reservedQuantity(), "backordered", l.backorderedQuantity())).toList();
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
