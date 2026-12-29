package com.stanford.erp.inventory;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.inventory.InventoryDtos.ProductView;
import com.stanford.erp.inventory.InventoryDtos.UomView;
import com.stanford.erp.inventory.LotDtos.LotQuantity;
import com.stanford.erp.inventory.LotDtos.LotRequest;
import com.stanford.erp.inventory.LotService.Entry;
import com.stanford.erp.inventory.LotService.Way;
import com.stanford.erp.inventory.StockDtos.BalanceView;
import com.stanford.erp.inventory.StockDtos.Discrepancy;
import com.stanford.erp.inventory.StockDtos.MovementRequest;
import com.stanford.erp.inventory.StockDtos.MovementView;
import com.stanford.erp.inventory.StockDtos.Paged;
import com.stanford.erp.inventory.StockDtos.Reconciliation;
import com.stanford.erp.inventory.StockDtos.TransferRequest;
import com.stanford.erp.inventory.StockDtos.TransferView;
import com.stanford.erp.inventory.StockDtos.WarehouseView;
import com.stanford.erp.organization.OrganizationDtos.CompanyRef;
import com.stanford.erp.organization.OrganizationDtos.WarehouseRef;
import com.stanford.erp.organization.OrganizationService;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import com.stanford.erp.platform.web.RequestIdFilter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StockService {

    public record PostResult(MovementView movement, boolean replayed) {}

    public record TransferResult(TransferView transfer, boolean replayed) {}

    /** The business document behind a movement, such as a goods receipt. */
    public record DocumentSource(String type, UUID id, String number) {}

    /**
     * unitCost is per base unit, in the company's base currency, excluding tax: what arriving goods cost, or what goods
     * being taken back had cost. lots: which batches or serial numbers, for a product tracked that way.
     */
    public record DocumentLine(UUID id, UUID productId, BigDecimal quantity, BigDecimal unitCost, List<LotRequest> lots) {}

    static final BigDecimal MAX_QUANTITY = new BigDecimal("999999999");
    private static final String NON_NEGATIVE = "stock_balances_non_negative";
    private static final String RESERVED_COVERED = "stock_balances_reserved_covered";
    private static final Set<String> TYPES = Set.of("RECEIPT", "ISSUE", "ADJUSTMENT", "TRANSFER_OUT", "TRANSFER_IN");
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGE = 100_000;

    private final StockRepository stock;
    private final InventoryRepository inventory;
    private final ValuationService valuation;
    private final LotService lots;
    private final LotRepository lotRows;
    private final OrganizationService organization;
    private final PermissionService permissions;
    private final AuditService audit;

    public StockService(StockRepository stock, InventoryRepository inventory, ValuationService valuation, LotService lots,
                        LotRepository lotRows, OrganizationService organization, PermissionService permissions, AuditService audit) {
        this.stock = stock;
        this.inventory = inventory;
        this.valuation = valuation;
        this.lots = lots;
        this.lotRows = lotRows;
        this.organization = organization;
        this.permissions = permissions;
        this.audit = audit;
    }

    // ================= posting =================

    @Transactional
    public PostResult receive(UUID companyId, MovementRequest r) {
        return post(companyId, "RECEIPT", r, InventoryPermissions.STOCK_POST);
    }

    @Transactional
    public PostResult issue(UUID companyId, MovementRequest r) {
        return post(companyId, "ISSUE", r, InventoryPermissions.STOCK_POST);
    }

    @Transactional
    public PostResult adjust(UUID companyId, MovementRequest r) {
        return post(companyId, "ADJUSTMENT", r, InventoryPermissions.STOCK_ADJUST);
    }

    private PostResult post(UUID companyId, String type, MovementRequest r, String permission) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(permission);
        CompanyRef company = organization.companyRef(companyId);

        BigDecimal requested = r.quantity();
        Optional<MovementView> replay = replay(tenant, r.idempotencyKey(), type, r.productId(), r.warehouseId(),
                "ISSUE".equals(type) ? requested.negate() : requested, r.unitCost(), r.lots());
        if (replay.isPresent()) {
            return new PostResult(replay.get(), true);
        }

        if ("ADJUSTMENT".equals(type) && (r.note() == null || r.note().isBlank())) {
            throw bad("note_required");
        }
        Instant when = occurredAt(r.occurredAt());
        boolean receiving = "RECEIPT".equals(type);
        ProductView product = stockableProduct(tenant, companyId, r.productId(), receiving);
        UomView unit = inventory.findUnit(tenant, product.baseUomId()).orElseThrow();
        WarehouseRef warehouse = warehouse(companyId, r.warehouseId(), receiving);
        BigDecimal quantity = checkQuantity(requested, unit.decimalPlaces(), "ADJUSTMENT".equals(type));
        BigDecimal signed = "ISSUE".equals(type) ? quantity.negate() : quantity;
        List<Entry> moving = lots.checked(product, unit.decimalPlaces(), quantity.abs(), r.lots());
        if (r.unitCost() != null) {
            if (signed.signum() < 0) {
                throw bad("unit_cost_not_allowed");   // what leaves is valued at the average
            }
            ValuationService.checkedCost(r.unitCost());
        }

        // Ledger first (a duplicate idempotency key fails here, before any total is touched), then value, then balance,
        // then the batches or serial numbers that make it up.
        UUID id = stock.insertMovement(tenant, companyId, product.id(), warehouse.id(), type, signed, r.unitCost(), null,
                blankToNull(r.note()), blankToNull(r.idempotencyKey()), when, ctx.userId(),
                MDC.get(RequestIdFilter.MDC_KEY));
        valuation.post(company, product.id(), id, signed, r.unitCost());
        applyBalance(tenant, companyId, product.id(), warehouse.id(), signed);
        lots.move(companyId, product, warehouse.id(), id, moving, signed.signum() > 0 ? Way.IN : Way.OUT, null);

        MovementView view = movement(tenant, id);
        if ("ADJUSTMENT".equals(type)) {
            audit.record("stock.adjusted", "stock", id, companyId, AuditService.summary(null, AuditService.details(
                    "sku", product.sku(), "warehouse", warehouse.code(), "quantity", view.quantity(),
                    "lots", view.lots().isEmpty() ? null : view.lots().stream().map(LotQuantity::code).toList(),
                    "note", view.note())));
        }
        return new PostResult(view, false);
    }

    @Transactional
    public TransferResult transfer(UUID companyId, TransferRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(InventoryPermissions.STOCK_POST);
        organization.requireCompany(companyId);

        if (r.fromWarehouseId().equals(r.toWarehouseId())) {
            throw bad("same_warehouse");
        }
        Optional<TransferView> replay = replayTransfer(tenant, r);
        if (replay.isPresent()) {
            return new TransferResult(replay.get(), true);
        }

        Instant when = occurredAt(r.occurredAt());
        ProductView product = stockableProduct(tenant, companyId, r.productId(), false);
        UomView unit = inventory.findUnit(tenant, product.baseUomId()).orElseThrow();
        WarehouseRef from = warehouse(companyId, r.fromWarehouseId(), false);
        WarehouseRef to = warehouse(companyId, r.toWarehouseId(), true);
        BigDecimal quantity = checkQuantity(r.quantity(), unit.decimalPlaces(), false);
        List<Entry> moving = lots.checked(product, unit.decimalPlaces(), quantity, r.lots());

        UUID transferId = UUID.randomUUID();
        String note = blankToNull(r.note());
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        UUID outId = stock.insertMovement(tenant, companyId, product.id(), from.id(), "TRANSFER_OUT", quantity.negate(),
                null, transferId, note, blankToNull(r.idempotencyKey()), when, ctx.userId(), requestId);
        UUID inId = stock.insertMovement(tenant, companyId, product.id(), to.id(), "TRANSFER_IN", quantity,
                null, transferId, note, null, when, ctx.userId(), requestId);

        // Always lock balance rows in the same order, whichever direction the stock moves. Without this, two opposite
        // transfers each hold one row and wait for the other: PostgreSQL then aborts one with a deadlock.
        List<UUID> lockOrder = List.of(from.id(), to.id()).stream()
                .sorted(Comparator.comparing(UUID::toString)).toList();
        for (UUID warehouseId : lockOrder) {
            applyBalance(tenant, companyId, product.id(), warehouseId,
                    warehouseId.equals(from.id()) ? quantity.negate() : quantity);
        }

        // Out before in: a serial number is never in two places.
        lots.move(companyId, product, from.id(), outId, moving, Way.OUT, null);
        lots.move(companyId, product, to.id(), inId, moving, Way.IN, null);

        return new TransferResult(new TransferView(transferId, movement(tenant, outId), movement(tenant, inId)), false);
    }

    // ================= posting for other modules =================

    /** May a document order or receive this much? Archived products are refused. Returns it at the unit's precision. */
    @Transactional(readOnly = true)
    public BigDecimal checkOrderable(UUID companyId, UUID productId, BigDecimal quantity) {
        return checkForDocument(companyId, productId, quantity, true);
    }

    /** The same for stock going out, which archived products still may. Says nothing about how much is on hand. */
    @Transactional(readOnly = true)
    public BigDecimal checkIssuable(UUID companyId, UUID productId, BigDecimal quantity) {
        return checkForDocument(companyId, productId, quantity, false);
    }

    private BigDecimal checkForDocument(UUID companyId, UUID productId, BigDecimal quantity, boolean requireActive) {
        UUID tenant = ContextHolder.requireTenant().tenantId();
        ProductView product = stockableProduct(tenant, companyId, productId, requireActive);
        UomView unit = inventory.findUnit(tenant, product.baseUomId()).orElseThrow();
        return checkQuantity(quantity, "SERIAL".equals(product.tracking()) ? 0 : unit.decimalPlaces(), false)
                .setScale(unit.decimalPlaces(), RoundingMode.UNNECESSARY);
    }

    /**
     * These post a document's lines to the ledger inside the document's own transaction, so both commit or neither
     * does. The calling module checks its own permission and passes positive quantities from the checks above.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void receiveForDocument(UUID companyId, UUID warehouseId, DocumentSource source, Instant occurredAt,
                                   List<DocumentLine> lines) {
        postForDocument(companyId, warehouseId, "RECEIPT", source, occurredAt, lines);
    }

    /** Goods that really left. Refused when they are no longer in this warehouse. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void issueForDocument(UUID companyId, UUID warehouseId, DocumentSource source, Instant occurredAt,
                                 List<DocumentLine> lines) {
        postForDocument(companyId, warehouseId, "ISSUE", source, occurredAt, lines);
    }

    /** Takes out stock that was recorded by mistake. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void correctForDocument(UUID companyId, UUID warehouseId, DocumentSource source, Instant occurredAt,
                                   List<DocumentLine> lines) {
        postForDocument(companyId, warehouseId, "ADJUSTMENT", source, occurredAt, lines);
    }

    private void postForDocument(UUID companyId, UUID warehouseId, String type, DocumentSource source,
                                 Instant occurredAt, List<DocumentLine> lines) {
        RequestContext ctx = ContextHolder.requireTenant();
        boolean receiving = "RECEIPT".equals(type);
        Instant when = occurredAt(occurredAt);
        CompanyRef company = organization.companyRef(companyId);
        WarehouseRef warehouse = warehouse(companyId, warehouseId, receiving);
        // Values and balances are locked in product order, so two documents with the same products cannot deadlock.
        List<DocumentLine> ordered = lines.stream()
                .sorted(Comparator.comparing((DocumentLine l) -> l.productId().toString())).toList();
        for (DocumentLine line : ordered) {
            BigDecimal signed = receiving ? line.quantity() : line.quantity().negate();
            ProductView product = product(ctx.tenantId(), companyId, line.productId());
            List<Entry> moving = checkedLots(product, line.quantity(), line.lots());
            UUID id = stock.insertDocumentMovement(ctx.tenantId(), companyId, line.productId(), warehouse.id(), type, signed,
                    line.unitCost(), source.type(), source.id(), line.id(), source.number(), null, when, ctx.userId(),
                    MDC.get(RequestIdFilter.MDC_KEY));
            valuation.post(company, line.productId(), id, signed, line.unitCost());
            applyBalance(ctx.tenantId(), companyId, line.productId(), warehouse.id(), signed);
            lots.move(companyId, product, warehouse.id(), id, moving, receiving ? Way.IN : Way.OUT, null);
        }
    }

    // ================= posting a stock count =================

    private List<Entry> checkedLots(ProductView product, BigDecimal quantity, List<LotRequest> requested) {
        return lots.checked(product, inventory.findUnit(ContextHolder.requireTenant().tenantId(), product.baseUomId())
                .orElseThrow().decimalPlaces(), quantity, requested);
    }

    /**
     * What one counted line found. lotId is null for an untracked product. difference is never zero; valueEntryNo is the product's last value entry when it was
     * counted. unitCost is only for found goods whose cost nobody knows.
     */
    record CountedDifference(UUID lineId, UUID productId, UUID lotId, boolean lotExpired, BigDecimal difference,
                             BigDecimal unitCost, long valueEntryNo, Instant countedAt, String note) {}

    /**
     * Posts differences, not totals, so whatever was sold or received since the count stays right. A correction made
     * since then is another matter: it may have fixed the same mistake, so that line has to be counted again.
     * What was found goes in before what is missing goes out: a batch booked under the wrong number is no shortage.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void postCount(CompanyRef company, UUID warehouseId, DocumentSource count, List<CountedDifference> lines) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        List<CountedDifference> ordered = lines.stream()
                .sorted(Comparator.comparing((CountedDifference l) -> l.productId().toString())
                        .thenComparing(l -> l.difference().signum() < 0)).toList();
        for (CountedDifference line : ordered) {
            UUID id = stock.insertDocumentMovement(tenant, company.id(), line.productId(), warehouseId, "ADJUSTMENT", line.difference(),
                    line.unitCost(), count.type(), count.id(), line.lineId(), count.number(), line.note(), line.countedAt(),
                    ctx.userId(), MDC.get(RequestIdFilter.MDC_KEY));
            valuation.post(company, line.productId(), id, line.difference(), line.unitCost());
            if (stock.correctedSince(tenant, company.id(), line.productId(), warehouseId, line.lotId(), line.valueEntryNo(), count.id())) {
                throw new BusinessRuleException(HttpStatus.CONFLICT, "count_outdated");
            }
            applyBalance(tenant, company.id(), line.productId(), warehouseId, line.difference());
            if (line.lotId() != null) {
                lots.moveCounted(company.id(), product(tenant, company.id(), line.productId()), warehouseId, id, line.lotId(),
                        line.lotExpired(), line.difference());
            }
        }
    }

    // ================= reservations for other modules =================

    /** What one document line would like to hold. */
    public record ReservationRequest(UUID lineId, UUID productId, BigDecimal quantity) {}

    /** What one document line holds. */
    public record Reservation(UUID lineId, UUID productId, UUID warehouseId, BigDecimal quantity) {}

    /** id is the shipment's own line; reservedLineId is the line that holds the stock. */
    public record ReservedShipmentLine(UUID id, UUID reservedLineId, UUID productId, BigDecimal quantity, List<LotRequest> lots) {}

    /**
     * Holds as much of each line as is free, which may be less than asked or nothing. Free stock is read under a row
     * lock, so two documents can never be promised the same units. The caller must hold a lock on its document.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveForDocument(UUID companyId, UUID warehouseId, String sourceType, UUID sourceId,
                                   List<ReservationRequest> requests) {
        UUID tenant = ContextHolder.requireTenant().tenantId();
        List<ReservationRequest> ordered = requests.stream()
                .sorted(Comparator.comparing((ReservationRequest l) -> l.productId().toString())).toList();
        for (ReservationRequest line : ordered) {
            BigDecimal held = stock.lockAvailable(tenant, companyId, line.productId(), warehouseId)
                    .orElse(BigDecimal.ZERO).min(line.quantity());
            if (held.signum() > 0) {
                stock.addReserved(tenant, companyId, line.productId(), warehouseId, held);
                stock.addReservation(tenant, companyId, line.productId(), warehouseId, sourceType, sourceId, line.lineId(), held);
            }
        }
    }

    /** Lets go of everything a document still holds. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseForDocument(UUID companyId, String sourceType, UUID sourceId) {
        UUID tenant = ContextHolder.requireTenant().tenantId();
        for (Reservation r : stock.reservations(tenant, sourceType, sourceId)) {
            stock.addReserved(tenant, companyId, r.productId(), r.warehouseId(), r.quantity().negate());
            stock.reduceReservation(tenant, sourceType, r.lineId(), r.quantity());
        }
    }

    /**
     * Issues stock out of what a document holds. The caller has checked that each line holds enough. What is held is a
     * quantity: which batches or serial numbers leave is decided here, but never one that had expired on the day it left.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void shipReserved(UUID companyId, UUID warehouseId, DocumentSource shipment, String reservedFor,
                             Instant occurredAt, List<ReservedShipmentLine> lines) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        Instant when = occurredAt(occurredAt);
        CompanyRef company = organization.companyRef(companyId);
        List<ReservedShipmentLine> ordered = lines.stream()
                .sorted(Comparator.comparing((ReservedShipmentLine l) -> l.productId().toString())).toList();
        for (ReservedShipmentLine line : ordered) {
            ProductView product = product(tenant, companyId, line.productId());
            List<Entry> moving = checkedLots(product, line.quantity(), line.lots());
            UUID id = stock.insertDocumentMovement(tenant, companyId, line.productId(), warehouseId, "ISSUE", line.quantity().negate(),
                    null, shipment.type(), shipment.id(), line.id(), shipment.number(), null, when, ctx.userId(),
                    MDC.get(RequestIdFilter.MDC_KEY));
            valuation.post(company, line.productId(), id, line.quantity().negate(), null);
            stock.decreaseReserved(tenant, companyId, line.productId(), warehouseId, line.quantity());
            stock.reduceReservation(tenant, reservedFor, line.reservedLineId(), line.quantity());
            lots.move(companyId, product, warehouseId, id, moving, Way.SHIP, when.atZone(ZoneId.of(company.timezone())).toLocalDate());
        }
    }

    private void applyBalance(UUID tenant, UUID companyId, UUID productId, UUID warehouseId, BigDecimal delta) {
        try {
            if (delta.signum() > 0) {
                stock.increase(tenant, companyId, productId, warehouseId, delta);
            } else if (!stock.decrease(tenant, companyId, productId, warehouseId, delta.negate())) {
                throw insufficientStock();   // there has never been any stock here
            }
        } catch (DataIntegrityViolationException e) {
            String cause = e.getMostSpecificCause().getMessage();
            if (cause != null && cause.contains(NON_NEGATIVE)) {
                throw insufficientStock();
            }
            if (cause != null && cause.contains(RESERVED_COVERED)) {
                throw new BusinessRuleException(HttpStatus.CONFLICT, "stock_reserved");
            }
            throw e;
        }
    }

    // ================= idempotent replays =================

    private Optional<MovementView> replay(UUID tenant, String key, String type, UUID productId, UUID warehouseId,
                                          BigDecimal delta, BigDecimal unitCost, List<LotRequest> requested) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        Optional<MovementView> existing = stock.findByIdempotencyKey(tenant, key);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        MovementView m = existing.get();
        boolean same = m.type().equals(type) && m.productId().equals(productId)
                && m.warehouseId().equals(warehouseId) && new BigDecimal(m.quantity()).compareTo(delta) == 0
                && sameCost(stock.givenUnitCost(tenant, m.id()).orElse(null), unitCost)
                && lots.same(tenant, m.id(), requested);
        if (!same) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "idempotency_conflict");
        }
        return Optional.of(withLots(tenant, List.of(m)).getFirst());
    }

    private static boolean sameCost(BigDecimal a, BigDecimal b) {
        return a == null || b == null ? a == b : a.compareTo(b) == 0;
    }

    private Optional<TransferView> replayTransfer(UUID tenant, TransferRequest r) {
        String key = r.idempotencyKey();
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        Optional<MovementView> existing = stock.findByIdempotencyKey(tenant, key);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        MovementView out = existing.get();
        MovementView in = out.transferId() == null ? null : stock.findTransferLegs(tenant, out.transferId()).stream()
                .filter(m -> "TRANSFER_IN".equals(m.type())).findFirst().orElse(null);
        boolean same = in != null && "TRANSFER_OUT".equals(out.type()) && out.productId().equals(r.productId())
                && out.warehouseId().equals(r.fromWarehouseId()) && in.warehouseId().equals(r.toWarehouseId())
                && new BigDecimal(in.quantity()).compareTo(r.quantity()) == 0
                && lots.same(tenant, out.id(), r.lots());
        if (!same) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "idempotency_conflict");
        }
        List<MovementView> legs = withLots(tenant, List.of(out, in));
        return Optional.of(new TransferView(out.transferId(), legs.getFirst(), legs.getLast()));
    }

    // ================= reads =================

    @Transactional(readOnly = true)
    public List<WarehouseView> warehouses(UUID companyId) {
        permissions.require(InventoryPermissions.STOCK_READ);
        organization.requireCompany(companyId);
        return organization.listActiveWarehouses(companyId).stream()
                .map(w -> new WarehouseView(w.id(), w.code(), w.name())).toList();
    }

    @Transactional(readOnly = true)
    public Paged<BalanceView> balances(UUID companyId, UUID warehouseId, UUID productId, String q,
                                       boolean includeZero, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.STOCK_READ);
        organization.requireCompany(companyId);
        int safeSize = clampSize(size);
        int safePage = clampPage(page);
        List<BalanceView> rows = stock.listBalances(ctx.tenantId(), companyId, warehouseId, productId, q, includeZero,
                safeSize + 1, (long) safePage * safeSize);
        return paged(rows, safePage, safeSize);
    }

    private MovementView movement(UUID tenant, UUID id) {
        return withLots(tenant, List.of(stock.findMovement(tenant, id).orElseThrow())).getFirst();
    }

    private List<MovementView> withLots(UUID tenant, List<MovementView> movements) {
        Map<UUID, List<LotQuantity>> moved = lotRows.ofMovements(tenant, movements.stream().map(MovementView::id).toList());
        return movements.stream().map(m -> m.with(moved.getOrDefault(m.id(), List.of()))).toList();
    }

    /** With lotId: where a batch or serial number came from and where it went, for example to recall it. */
    @Transactional(readOnly = true)
    public Paged<MovementView> movements(UUID companyId, UUID warehouseId, UUID productId, UUID lotId, String type,
                                         int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.STOCK_READ);
        organization.requireCompany(companyId);
        String filter = type == null || type.isBlank() ? null : type.trim();
        if (filter != null && !TYPES.contains(filter)) {
            throw bad("invalid_type");
        }
        int safeSize = clampSize(size);
        int safePage = clampPage(page);
        List<MovementView> rows = stock.listMovements(ctx.tenantId(), companyId, warehouseId, productId, lotId, filter,
                safeSize + 1, (long) safePage * safeSize);
        return paged(withLots(ctx.tenantId(), rows), safePage, safeSize);
    }

    /** Proves the snapshot equals the ledger, in total and for every batch and serial number. Anything reported here is a bug or tampering: investigate. */
    @Transactional(readOnly = true)
    public Reconciliation reconcile(UUID companyId) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.STOCK_READ);
        organization.requireCompany(companyId);
        List<Discrepancy> found = new ArrayList<>(stock.reconcile(ctx.tenantId(), companyId));
        found.addAll(lotRows.reconcile(ctx.tenantId(), companyId));
        return new Reconciliation(found.isEmpty(), found);
    }

    // ================= rules =================

    private ProductView product(UUID tenant, UUID companyId, UUID productId) {
        return inventory.findProduct(tenant, companyId, productId).orElseThrow(() -> bad("unknown_product"));
    }

    ProductView stockableProduct(UUID tenant, UUID companyId, UUID productId, boolean requireActive) {
        ProductView p = inventory.findProduct(tenant, companyId, productId).orElseThrow(() -> bad("unknown_product"));
        if (!"GOODS".equals(p.kind())) {
            throw bad("not_stockable");
        }
        if (requireActive && !"ACTIVE".equals(p.status())) {
            throw bad("product_archived");         // archived products may still send stock out, never take more in
        }
        return p;
    }

    WarehouseRef warehouse(UUID companyId, UUID warehouseId, boolean requireActive) {
        WarehouseRef w = organization.findWarehouse(warehouseId)
                .filter(x -> x.companyId().equals(companyId)).orElseThrow(() -> bad("unknown_warehouse"));
        if (requireActive && !"ACTIVE".equals(w.status())) {
            throw bad("warehouse_archived");
        }
        return w;
    }

    private static BigDecimal checkQuantity(BigDecimal q, int decimals, boolean signed) {
        if (q.signum() == 0 || (!signed && q.signum() < 0) || q.abs().compareTo(MAX_QUANTITY) > 0) {
            throw bad("invalid_quantity");
        }
        if (q.stripTrailingZeros().scale() > decimals) {
            throw bad("too_many_decimals");
        }
        return q.setScale(decimals, RoundingMode.UNNECESSARY);
    }

    private static Instant occurredAt(Instant requested) {
        Instant now = Instant.now();
        if (requested == null) {
            return now;
        }
        if (requested.isAfter(now.plus(Duration.ofMinutes(5)))) {
            throw bad("invalid_date");
        }
        return requested;
    }

    // ================= helpers =================

    static <T> Paged<T> paged(List<T> rows, int page, int size) {
        boolean hasMore = rows.size() > size;
        return new Paged<>(hasMore ? List.copyOf(rows.subList(0, size)) : rows, page, size, hasMore);
    }

    static int clampSize(int size) {
        return Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    }

    static int clampPage(int page) {
        return Math.min(Math.max(page, 0), MAX_PAGE);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static BusinessRuleException bad(String code) {
        return new BusinessRuleException(HttpStatus.BAD_REQUEST, code);
    }

    private static BusinessRuleException insufficientStock() {
        return new BusinessRuleException(HttpStatus.CONFLICT, "insufficient_stock");
    }
}