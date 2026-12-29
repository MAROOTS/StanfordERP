package com.stanford.erp.inventory;

import com.stanford.erp.inventory.StockDtos.BalanceView;
import com.stanford.erp.inventory.StockDtos.MovementRequest;
import com.stanford.erp.inventory.StockDtos.MovementView;
import com.stanford.erp.inventory.StockDtos.Paged;
import com.stanford.erp.inventory.StockDtos.Reconciliation;
import com.stanford.erp.inventory.StockDtos.TransferRequest;
import com.stanford.erp.inventory.StockDtos.TransferView;
import com.stanford.erp.inventory.StockDtos.WarehouseView;
import com.stanford.erp.inventory.StockService.PostResult;
import com.stanford.erp.inventory.StockService.TransferResult;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 201 when a movement is posted, 200 when an idempotent retry returns the original. */
@RestController
@RequestMapping("/api/v1/companies/{companyId}/stock")
public class StockController {

    private final StockService service;

    public StockController(StockService service) {
        this.service = service;
    }

    @GetMapping("/warehouses")
    public List<WarehouseView> warehouses(@PathVariable UUID companyId) {
        return service.warehouses(companyId);
    }

    @GetMapping("/balances")
    public Paged<BalanceView> balances(@PathVariable UUID companyId,
                                       @RequestParam(required = false) UUID warehouseId,
                                       @RequestParam(required = false) UUID productId,
                                       @RequestParam(required = false) String q,
                                       @RequestParam(defaultValue = "false") boolean includeZero,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "25") int size) {
        return service.balances(companyId, warehouseId, productId, q, includeZero, page, size);
    }

    @GetMapping("/movements")
    public Paged<MovementView> movements(@PathVariable UUID companyId,
                                         @RequestParam(required = false) UUID warehouseId,
                                         @RequestParam(required = false) UUID productId,
                                         @RequestParam(required = false) UUID lotId,
                                         @RequestParam(required = false) String type,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "25") int size) {
        return service.movements(companyId, warehouseId, productId, lotId, type, page, size);
    }

    @GetMapping("/reconciliation")
    public Reconciliation reconciliation(@PathVariable UUID companyId) {
        return service.reconcile(companyId);
    }

    @PostMapping("/receipts")
    public ResponseEntity<MovementView> receipt(@PathVariable UUID companyId, @Valid @RequestBody MovementRequest body) {
        return respond(service.receive(companyId, body));
    }

    @PostMapping("/issues")
    public ResponseEntity<MovementView> issue(@PathVariable UUID companyId, @Valid @RequestBody MovementRequest body) {
        return respond(service.issue(companyId, body));
    }

    @PostMapping("/adjustments")
    public ResponseEntity<MovementView> adjustment(@PathVariable UUID companyId, @Valid @RequestBody MovementRequest body) {
        return respond(service.adjust(companyId, body));
    }

    @PostMapping("/transfers")
    public ResponseEntity<TransferView> transfer(@PathVariable UUID companyId, @Valid @RequestBody TransferRequest body) {
        TransferResult result = service.transfer(companyId, body);
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(result.transfer());
    }

    private static ResponseEntity<MovementView> respond(PostResult result) {
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(result.movement());
    }
}