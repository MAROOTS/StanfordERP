package com.stanford.erp.inventory;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.inventory.InventoryDtos.ProductView;
import com.stanford.erp.inventory.LotDtos.ExpiryRequest;
import com.stanford.erp.inventory.LotDtos.LotChoice;
import com.stanford.erp.inventory.LotDtos.LotQuantity;
import com.stanford.erp.inventory.LotDtos.LotRequest;
import com.stanford.erp.inventory.LotDtos.LotView;
import com.stanford.erp.inventory.LotRepository.Lot;
import com.stanford.erp.inventory.LotRepository.Moved;
import com.stanford.erp.inventory.StockDtos.Paged;
import com.stanford.erp.organization.OrganizationService;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.document.RequestFingerprint;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Which batches or serial numbers move. The ledger calls this for every movement of a tracked product. */
@Service
public class LotService {

    /** One lot of a movement, checked and in capitals. quantity is positive. */
    record Entry(String code, LocalDate expiresOn, BigDecimal quantity) {}

    /** SHIP is the one way out that expired stock may not take, and that uses up reservations instead of threatening them. */
    enum Way { IN, OUT, SHIP }

    private static final Pattern CODE = Pattern.compile("[\\x20-\\x7E]{1,60}");
    private static final int MAX_LOTS = 500;
    private static final int MAX_CHOICES = 1000;
    private static final int MAX_DAYS = 3650;

    private final LotRepository repo;
    private final OrganizationService organization;
    private final PermissionService permissions;
    private final AuditService audit;

    public LotService(LotRepository repo, OrganizationService organization, PermissionService permissions, AuditService audit) {
        this.repo = repo;
        this.organization = organization;
        this.permissions = permissions;
        this.audit = audit;
    }

    // ================= checking what was asked =================

    /** The lots of one movement: none for an untracked product, otherwise exactly as much as moves. quantity is positive. */
    List<Entry> checked(ProductView product, int decimals, BigDecimal quantity, List<LotRequest> requested) {
        boolean none = requested == null || requested.isEmpty();
        if ("NONE".equals(product.tracking())) {
            if (!none) {
                throw bad("lots_not_allowed");
            }
            return List.of();
        }
        if (none) {
            throw bad("lots_required");
        }
        if (requested.size() > MAX_LOTS) {
            throw bad("too_many_lots");
        }
        boolean serial = "SERIAL".equals(product.tracking());
        Map<String, Entry> entries = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (LotRequest r : requested) {
            String code = code(r.code());
            BigDecimal part = r.quantity() == null && serial ? BigDecimal.ONE : r.quantity();
            if (part == null || part.signum() <= 0 || (serial && part.compareTo(BigDecimal.ONE) != 0)) {
                throw bad("invalid_lot_quantity");
            }
            if (part.stripTrailingZeros().scale() > decimals) {
                throw bad("too_many_decimals");
            }
            if (serial && r.expiresOn() != null) {
                throw bad("expiry_not_allowed");
            }
            if (entries.put(code, new Entry(code, r.expiresOn(), part)) != null) {
                throw bad("duplicate_lot");
            }
            total = total.add(part);
        }
        if (total.compareTo(quantity) != 0) {
            throw bad("lots_mismatch");
        }
        return List.copyOf(entries.values());
    }

    /** How a batch or serial number is written, however it was typed. */
    public static String code(String requested) {
        String code = requested == null ? "" : requested.trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(code).matches()) {
            throw bad("invalid_lot_code");
        }
        return code;
    }

    /** For telling a retry from a different request: the order in which lots are named does not matter. */
    public static String fingerprint(List<LotRequest> lots) {
        return lots == null || lots.isEmpty() ? "" : lots.stream().map(l -> RequestFingerprint.text(l.code().trim().toUpperCase(Locale.ROOT))
                + "/" + RequestFingerprint.text(l.expiresOn()) + "/" + RequestFingerprint.number(l.quantity())).sorted().toList().toString();
    }

    /** Did this movement move exactly these? */
    boolean same(UUID tenant, UUID movementId, List<LotRequest> requested) {
        Map<String, BigDecimal> asked = new HashMap<>();
        for (LotRequest r : requested == null ? List.<LotRequest>of() : requested) {
            asked.put(code(r.code()), (r.quantity() == null ? BigDecimal.ONE : r.quantity()).stripTrailingZeros());
        }
        Map<String, BigDecimal> moved = new HashMap<>();
        for (LotQuantity l : repo.ofMovements(tenant, List.of(movementId)).getOrDefault(movementId, List.of())) {
            moved.put(l.code(), new BigDecimal(l.quantity()).stripTrailingZeros());
        }
        return asked.equals(moved);
    }

    // ================= moving =================

    /** Call after the balance row has been changed, and so locked. shippedOn is only for SHIP. */
    void move(UUID companyId, ProductView product, UUID warehouseId, UUID movementId, List<Entry> entries, Way way, LocalDate shippedOn) {
        if (entries.isEmpty()) {
            return;
        }
        Map<String, Lot> lots = way == Way.IN ? obtain(companyId, product, entries) : known(companyId, product.id(), entries);
        List<Moved> moved = new ArrayList<>();
        boolean good = false;
        for (Entry e : entries) {
            Lot lot = lots.get(e.code());
            if (way == Way.SHIP && lot.expiresOn() != null && lot.expiresOn().isBefore(shippedOn)) {
                throw conflict("lot_expired");
            }
            good |= !lot.expired();
            moved.add(new Moved(lot.id(), e.quantity()));
        }
        apply(companyId, product, warehouseId, movementId, moved, way, good);
    }

    /** The same for one lot that is already known: a line of a stock count. */
    void moveCounted(UUID companyId, ProductView product, UUID warehouseId, UUID movementId, UUID lotId, boolean expired, BigDecimal difference) {
        apply(companyId, product, warehouseId, movementId, List.of(new Moved(lotId, difference.abs())),
                difference.signum() > 0 ? Way.IN : Way.OUT, !expired);
    }

    private void apply(UUID companyId, ProductView product, UUID warehouseId, UUID movementId, List<Moved> moved, Way way, boolean good) {
        UUID tenant = ContextHolder.requireTenant().tenantId();
        if (way == Way.IN) {
            try {
                repo.put(tenant, companyId, product.id(), warehouseId, product.tracking(), moved);
            } catch (DataIntegrityViolationException e) {
                if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("stock_lot_balances_serial")) {
                    throw conflict("serial_in_stock");
                }
                throw e;
            }
        } else if (!repo.take(tenant, companyId, product.id(), warehouseId, moved)) {
            throw conflict("lot_not_in_stock");
        }
        repo.addToMovement(tenant, companyId, product.id(), movementId, moved, way == Way.IN);
        // Taking expired stock away harms no order. Taking good stock may leave a promise covered by expired stock only.
        if (way == Way.OUT && good && !repo.coversReserved(tenant, companyId, product.id(), warehouseId)) {
            throw conflict("stock_reserved");
        }
    }

    private Map<String, Lot> known(UUID companyId, UUID productId, List<Entry> entries) {
        Map<String, Lot> lots = repo.find(ContextHolder.requireTenant().tenantId(), companyId, productId,
                entries.stream().map(Entry::code).toList());
        if (lots.size() < entries.size()) {
            throw conflict("lot_not_in_stock");
        }
        return lots;
    }

    /** For goods found while counting: the lot's id, or null for an untracked product. */
    UUID found(UUID companyId, ProductView product, String code, LocalDate expiresOn) {
        List<Entry> entry = checked(product, 0, BigDecimal.ONE,
                code == null ? null : List.of(new LotRequest(code, expiresOn, BigDecimal.ONE)));
        return entry.isEmpty() ? null : obtain(companyId, product, entry).get(entry.getFirst().code()).id();
    }

    /** Finds the lots, or puts them on record. A batch has one expiry date, whoever types it. */
    private Map<String, Lot> obtain(UUID companyId, ProductView product, List<Entry> entries) {
        RequestContext ctx = ContextHolder.requireTenant();
        List<String> codes = entries.stream().map(Entry::code).toList();
        Map<String, Lot> lots = repo.find(ctx.tenantId(), companyId, product.id(), codes);
        if (lots.size() < entries.size()) {
            repo.addMissing(ctx.tenantId(), companyId, product.id(), product.tracking(), ctx.userId(),
                    entries.stream().filter(e -> !lots.containsKey(e.code())).toList());
            lots.putAll(repo.find(ctx.tenantId(), companyId, product.id(), codes));
        }
        for (Entry e : entries) {
            if (e.expiresOn() != null && !e.expiresOn().equals(lots.get(e.code()).expiresOn())) {
                throw conflict("lot_expiry_mismatch");
            }
        }
        return lots;
    }

    // ================= for other modules and screens =================

    /** For a document that ships: the caller has checked its own permission. Soonest to expire first, nothing expired. */
    @Transactional(readOnly = true)
    public List<LotChoice> shippable(UUID companyId, UUID warehouseId, UUID productId) {
        return repo.choices(ContextHolder.requireTenant().tenantId(), companyId, productId, warehouseId, false, MAX_CHOICES);
    }

    @Transactional(readOnly = true)
    public List<LotChoice> choices(UUID companyId, UUID warehouseId, UUID productId) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.STOCK_READ);
        organization.requireCompany(companyId);
        return repo.choices(ctx.tenantId(), companyId, productId, warehouseId, true, MAX_CHOICES);
    }

    @Transactional(readOnly = true)
    public Paged<LotView> list(UUID companyId, UUID warehouseId, String q, Integer expiringWithin, int page, int size) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.STOCK_READ);
        organization.requireCompany(companyId);
        Integer days = expiringWithin == null ? null : Math.min(Math.max(expiringWithin, -1), MAX_DAYS);   // -1: expired already
        int safeSize = StockService.clampSize(size);
        int safePage = StockService.clampPage(page);
        return StockService.paged(repo.list(ctx.tenantId(), companyId, warehouseId, q, days, safeSize + 1,
                (long) safePage * safeSize), safePage, safeSize);
    }

    /** Corrects a mistyped expiry date. It decides what can be sold, so it takes the right to adjust stock and a reason. */
    @Transactional
    public void changeExpiry(UUID companyId, UUID lotId, ExpiryRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(InventoryPermissions.STOCK_ADJUST);
        organization.requireCompany(companyId);
        LotView lot = repo.lock(ctx.tenantId(), companyId, lotId)
                .orElseThrow(() -> new BusinessRuleException(HttpStatus.NOT_FOUND, "not_found"));
        if (!"BATCH".equals(lot.tracking())) {
            throw bad("expiry_not_allowed");
        }
        if (lot.version() != r.version()) {
            throw conflict("stale_version");
        }
        if (Objects.equals(lot.expiresOn(), r.expiresOn())) {
            return;
        }
        repo.setExpiry(ctx.tenantId(), lotId, r.expiresOn(), ctx.userId());
        audit.record("batch.expiry_changed", "batch", lotId, companyId, AuditService.summary(
                AuditService.details("sku", lot.sku(), "batch", lot.code(), "expiresOn", lot.expiresOn()),
                AuditService.details("expiresOn", r.expiresOn(), "reason", r.reason().trim())));
    }

    private static BusinessRuleException bad(String code) {
        return new BusinessRuleException(HttpStatus.BAD_REQUEST, code);
    }

    private static BusinessRuleException conflict(String code) {
        return new BusinessRuleException(HttpStatus.CONFLICT, code);
    }
}
