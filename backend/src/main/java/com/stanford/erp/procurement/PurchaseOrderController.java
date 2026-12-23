package com.stanford.erp.procurement;

import com.stanford.erp.procurement.GoodsReturnDtos.ReturnRequest;
import com.stanford.erp.procurement.GoodsReturnDtos.ReturnView;
import com.stanford.erp.procurement.PurchaseOrderDtos.ApproveRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.EndRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderCreateRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderPage;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderUpdateRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.OrderView;
import com.stanford.erp.procurement.PurchaseOrderDtos.ReceiptRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.ReceiptView;
import com.stanford.erp.procurement.PurchaseOrderDtos.SettingsRequest;
import com.stanford.erp.procurement.PurchaseOrderDtos.SettingsView;
import com.stanford.erp.procurement.PurchaseOrderDtos.WarehouseOption;
import com.stanford.erp.procurement.PurchaseOrderService.Posted;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 201 when a document is created, 200 when an idempotent retry returns the original. */
@RestController
@RequestMapping("/api/v1/companies/{companyId}")
public class PurchaseOrderController {

    private final PurchaseOrderService service;
    private final GoodsReturnService returns;

    public PurchaseOrderController(PurchaseOrderService service, GoodsReturnService returns) {
        this.service = service;
        this.returns = returns;
    }

    @GetMapping("/purchasing/settings")
    public SettingsView settings(@PathVariable UUID companyId) {
        return service.settings(companyId);
    }

    @PutMapping("/purchasing/settings")
    public SettingsView updateSettings(@PathVariable UUID companyId, @Valid @RequestBody SettingsRequest body) {
        return service.updateSettings(companyId, body);
    }

    /** Lets buyers and receivers pick a warehouse without needing access to stock levels. */
    @GetMapping("/purchasing/warehouses")
    public List<WarehouseOption> warehouses(@PathVariable UUID companyId) {
        return service.warehouses(companyId);
    }

    @GetMapping("/purchase-orders")
    public OrderPage list(@PathVariable UUID companyId,
                          @RequestParam(required = false) String q,
                          @RequestParam(required = false) String status,
                          @RequestParam(defaultValue = "0") int page,
                          @RequestParam(defaultValue = "25") int size) {
        return service.list(companyId, q, status, page, size);
    }

    @GetMapping("/purchase-orders/{id}")
    public OrderView get(@PathVariable UUID companyId, @PathVariable UUID id) {
        return service.get(companyId, id);
    }

    @PostMapping("/purchase-orders")
    public ResponseEntity<OrderView> create(@PathVariable UUID companyId, @Valid @RequestBody OrderCreateRequest body) {
        return respond(service.create(companyId, body));
    }

    @PutMapping("/purchase-orders/{id}")
    public OrderView update(@PathVariable UUID companyId, @PathVariable UUID id,
                            @Valid @RequestBody OrderUpdateRequest body) {
        return service.update(companyId, id, body);
    }

    @PostMapping("/purchase-orders/{id}/approve")
    public OrderView approve(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody ApproveRequest body) {
        return service.approve(companyId, id, body);
    }

    @PostMapping("/purchase-orders/{id}/cancel")
    public OrderView cancel(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody EndRequest body) {
        return service.cancel(companyId, id, body);
    }

    @PostMapping("/purchase-orders/{id}/close")
    public OrderView close(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody EndRequest body) {
        return service.close(companyId, id, body);
    }

    @PostMapping("/purchase-orders/{id}/receipts")
    public ResponseEntity<ReceiptView> receive(@PathVariable UUID companyId, @PathVariable UUID id,
                                               @Valid @RequestBody ReceiptRequest body) {
        return respond(service.receive(companyId, id, body));
    }

    /** Corrects a wrong receipt, or returns received goods to the supplier. */
    @PostMapping("/purchase-orders/{id}/receipts/{receiptId}/returns")
    public ResponseEntity<ReturnView> returnGoods(@PathVariable UUID companyId, @PathVariable UUID id,
                                                  @PathVariable UUID receiptId, @Valid @RequestBody ReturnRequest body) {
        return respond(returns.post(companyId, id, receiptId, body));
    }

    private static <T> ResponseEntity<T> respond(Posted<T> result) {
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(result.document());
    }
}
