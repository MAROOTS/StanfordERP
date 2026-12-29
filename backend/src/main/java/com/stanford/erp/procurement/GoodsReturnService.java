package com.stanford.erp.procurement;

import static com.stanford.erp.platform.document.RequestFingerprint.number;
import static com.stanford.erp.platform.document.RequestFingerprint.text;

import com.stanford.erp.identity.PermissionService;
import com.stanford.erp.inventory.LotDtos.LotQuantity;
import com.stanford.erp.inventory.LotDtos.LotRequest;
import com.stanford.erp.inventory.LotService;
import com.stanford.erp.inventory.StockService;
import com.stanford.erp.inventory.StockService.DocumentLine;
import com.stanford.erp.inventory.StockService.DocumentSource;
import com.stanford.erp.organization.OrganizationDtos.CompanyRef;
import com.stanford.erp.organization.OrganizationService;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.document.DocumentNumbers;
import com.stanford.erp.platform.document.RequestFingerprint;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import com.stanford.erp.procurement.GoodsReturnDtos.ReturnLineRequest;
import com.stanford.erp.procurement.GoodsReturnDtos.ReturnRequest;
import com.stanford.erp.procurement.GoodsReturnDtos.ReturnView;
import com.stanford.erp.procurement.GoodsReturnRepository.Existing;
import com.stanford.erp.procurement.GoodsReturnRepository.Receipt;
import com.stanford.erp.procurement.GoodsReturnRepository.ReceiptLine;
import com.stanford.erp.procurement.GoodsReturnRepository.ReceiptLot;
import com.stanford.erp.procurement.PurchaseOrderRepository.Header;
import com.stanford.erp.procurement.PurchaseOrderService.Posted;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Takes back all or part of a goods receipt, as a new document: the receipt itself never changes. Goods leave at the
 * unit cost they arrived with.
 */
@Service
public class GoodsReturnService {

    private final GoodsReturnRepository repo;
    private final PurchaseOrderRepository orders;
    private final DocumentNumbers numbers;
    private final StockService stock;
    private final OrganizationService organization;
    private final PermissionService permissions;
    private final AuditService audit;

    public GoodsReturnService(GoodsReturnRepository repo, PurchaseOrderRepository orders, DocumentNumbers numbers,
                              StockService stock, OrganizationService organization, PermissionService permissions,
                              AuditService audit) {
        this.repo = repo;
        this.orders = orders;
        this.numbers = numbers;
        this.stock = stock;
        this.organization = organization;
        this.permissions = permissions;
        this.audit = audit;
    }

    @Transactional
    public Posted<ReturnView> post(UUID companyId, UUID orderId, UUID receiptId, ReturnRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(ProcurementPermissions.RETURN_POST);
        CompanyRef company = organization.companyRef(companyId);
        if (!orders.lock(tenant, companyId, orderId)) {
            throw notFound();
        }

        // After the lock, so a retry racing the original waits for it and then finds it.
        String hash = fingerprint(orderId, receiptId, r);
        Existing existing = repo.findByKey(tenant, r.idempotencyKey()).orElse(null);
        if (existing != null) {
            RequestFingerprint.requireSame(existing.requestHash(), hash);
            return new Posted<>(find(tenant, orderId, existing.id()), true);
        }

        Header order = orders.find(tenant, companyId, orderId).orElseThrow();
        Receipt receipt = repo.findReceipt(tenant, orderId, receiptId).orElseThrow(GoodsReturnService::notFound);
        boolean correction = "CORRECTION".equals(r.kind());
        boolean closed = "CLOSED".equals(order.status());
        if (correction && r.warehouseId() != null && !r.warehouseId().equals(receipt.warehouseId())) {
            throw bad("wrong_warehouse");   // the mistake was made in the receipt's warehouse, so it is undone there
        }
        if (!correction && r.replacementExpected() && closed) {
            throw conflict("invalid_order_status");
        }
        if (r.returnedAt() != null && r.returnedAt().isBefore(receipt.receivedAt())) {
            throw bad("return_before_receipt");
        }
        boolean reopens = correction || r.replacementExpected();
        UUID warehouseId = r.warehouseId() == null ? receipt.warehouseId() : r.warehouseId();
        Instant returnedAt = r.returnedAt() == null ? Instant.now() : r.returnedAt();
        organization.findWarehouse(warehouseId).filter(w -> w.companyId().equals(companyId))
                .orElseThrow(() -> bad("unknown_warehouse"));

        String number = numbers.next(tenant, companyId, correction ? "GRC" : "RTS", company.today().getYear());
        UUID returnId = repo.insert(tenant, companyId, ctx.userId(), number, r.kind(), orderId, receiptId, warehouseId,
                reopens, returnedAt, r.reason().trim(), blankToNull(r.supplierReference()), r.idempotencyKey(), hash);

        Map<UUID, ReceiptLine> lines = repo.receiptLines(tenant, receiptId).stream()
                .collect(Collectors.toMap(ReceiptLine::id, Function.identity()));
        List<ReceiptLot> received = repo.receiptLots(tenant, orderId);
        List<DocumentLine> movements = new ArrayList<>();
        for (ReturnLineRequest requested : r.lines()) {
            ReceiptLine line = lines.remove(requested.receiptLineId());   // removed, so naming a line twice is refused
            if (line == null) {
                throw bad("unknown_receipt_line");
            }
            BigDecimal quantity = stock.checkIssuable(companyId, line.productId(), requested.quantity());
            if (line.returned().add(quantity).compareTo(line.quantity()) > 0) {
                throw conflict("over_return");
            }
            checkLots(received, line.id(), requested.lots());
            UUID lineId = repo.insertLine(tenant, companyId, returnId, receiptId, line, quantity);
            if (reopens) {
                orders.addReceived(tenant, line.orderLineId(), quantity.negate());
            }
            movements.add(new DocumentLine(lineId, line.productId(), quantity, line.unitCost(), requested.lots()));
        }
        if (correction) {
            stock.correctForDocument(companyId, warehouseId, new DocumentSource("RECEIPT_CORRECTION", returnId, number),
                    returnedAt, movements);
        } else {
            stock.issueForDocument(companyId, warehouseId, new DocumentSource("SUPPLIER_RETURN", returnId, number),
                    returnedAt, movements);
        }
        if (reopens && !closed) {
            orders.setReceivingStatus(tenant, orderId, ctx.userId());
        }

        ReturnView view = find(tenant, orderId, returnId);
        audit.record(correction ? "goods_receipt.corrected" : "goods_return.posted", "goods_return", returnId, companyId,
                AuditService.summary(null, AuditService.details("number", number, "order", order.number(),
                        "receipt", receipt.number(), "warehouse", view.warehouseCode(), "reopensOrder", reopens,
                        "reason", view.reason(), "lines", view.lines().stream()
                                .map(l -> AuditService.details("sku", l.sku(), "quantity", l.quantity(), "lots",
                                        l.lots().isEmpty() ? null : l.lots().stream().map(LotQuantity::code).toList())).toList())));
        return new Posted<>(view, false);
    }

    /** Only what this receipt line brought in can go back, batch by batch. The rest is for the stock ledger to check. */
    private static void checkLots(List<ReceiptLot> received, UUID receiptLineId, List<LotRequest> requested) {
        for (LotRequest lot : requested == null ? List.<LotRequest>of() : requested) {
            String code = LotService.code(lot.code());
            ReceiptLot from = received.stream().filter(x -> x.receiptLineId().equals(receiptLineId) && x.code().equals(code))
                    .findFirst().orElseThrow(() -> bad("lot_not_in_receipt"));
            BigDecimal quantity = lot.quantity() == null ? BigDecimal.ONE : lot.quantity();
            if (from.returned().add(quantity).compareTo(from.received()) > 0) {
                throw conflict("over_return");
            }
        }
    }

    private ReturnView find(UUID tenant, UUID orderId, UUID returnId) {
        return repo.list(tenant, orderId).stream().filter(x -> x.id().equals(returnId)).findFirst().orElseThrow();
    }

    private static String fingerprint(UUID orderId, UUID receiptId, ReturnRequest r) {
        List<Object> parts = new ArrayList<>(List.of(orderId, receiptId, r.kind(), text(r.warehouseId()),
                r.replacementExpected(), text(r.returnedAt()), text(r.reason()), text(r.supplierReference())));
        for (ReturnLineRequest l : r.lines()) {
            parts.add(List.of(l.receiptLineId(), number(l.quantity())));
            if (l.lots() != null && !l.lots().isEmpty()) {
                parts.add(LotService.fingerprint(l.lots()));
            }
        }
        return RequestFingerprint.of(parts);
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
