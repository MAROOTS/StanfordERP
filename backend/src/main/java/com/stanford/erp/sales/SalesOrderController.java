package com.stanford.erp.sales;

import com.stanford.erp.sales.CustomerDtos.Page;
import com.stanford.erp.inventory.LotDtos.LotChoice;
import com.stanford.erp.sales.SalesOrderDtos.EndRequest;
import com.stanford.erp.sales.SalesOrderDtos.OrderCreateRequest;
import com.stanford.erp.sales.SalesOrderDtos.OrderSummary;
import com.stanford.erp.sales.SalesOrderDtos.OrderUpdateRequest;
import com.stanford.erp.sales.SalesOrderDtos.OrderView;
import com.stanford.erp.sales.SalesOrderDtos.QuoteRequest;
import com.stanford.erp.sales.SalesOrderDtos.ShipmentRequest;
import com.stanford.erp.sales.SalesOrderDtos.ShipmentView;
import com.stanford.erp.sales.SalesOrderDtos.VersionRequest;
import com.stanford.erp.sales.SalesOrderDtos.WarehouseOption;
import com.stanford.erp.sales.SalesOrderService.Posted;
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
public class SalesOrderController {

    private final SalesOrderService service;

    public SalesOrderController(SalesOrderService service) {
        this.service = service;
    }

    /** Lets sales staff pick a warehouse without needing access to stock levels. */
    @GetMapping("/sales/warehouses")
    public List<WarehouseOption> warehouses(@PathVariable UUID companyId) {
        return service.warehouses(companyId);
    }

    @GetMapping("/sales-orders")
    public Page<OrderSummary> list(@PathVariable UUID companyId, @RequestParam(required = false) String q,
                                   @RequestParam(required = false) String status,
                                   @RequestParam(defaultValue = "false") boolean backordered,
                                   @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return service.list(companyId, q, status, backordered, page, size);
    }

    @GetMapping("/sales-orders/{id}")
    public OrderView get(@PathVariable UUID companyId, @PathVariable UUID id) {
        return service.get(companyId, id);
    }

    @PostMapping("/sales-orders")
    public ResponseEntity<OrderView> create(@PathVariable UUID companyId, @Valid @RequestBody OrderCreateRequest body) {
        return respond(service.create(companyId, body));
    }

    @PutMapping("/sales-orders/{id}")
    public OrderView update(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody OrderUpdateRequest body) {
        return service.update(companyId, id, body);
    }

    @PostMapping("/sales-orders/{id}/quote")
    public OrderView quote(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody QuoteRequest body) {
        return service.quote(companyId, id, body);
    }

    @PostMapping("/sales-orders/{id}/revise")
    public OrderView revise(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody VersionRequest body) {
        return service.revise(companyId, id, body);
    }

    @PostMapping("/sales-orders/{id}/confirm")
    public OrderView confirm(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody VersionRequest body) {
        return service.confirm(companyId, id, body);
    }

    @PostMapping("/sales-orders/{id}/reserve")
    public OrderView reserve(@PathVariable UUID companyId, @PathVariable UUID id) {
        return service.reserve(companyId, id);
    }

    @PostMapping("/sales-orders/{id}/cancel")
    public OrderView cancel(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody EndRequest body) {
        return service.cancel(companyId, id, body);
    }

    @PostMapping("/sales-orders/{id}/close")
    public OrderView close(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody EndRequest body) {
        return service.close(companyId, id, body);
    }

    @GetMapping("/sales-orders/{id}/lines/{lineId}/lots")
    public List<LotChoice> shippableLots(@PathVariable UUID companyId, @PathVariable UUID id, @PathVariable UUID lineId) {
        return service.shippableLots(companyId, id, lineId);
    }

    @PostMapping("/sales-orders/{id}/shipments")
    public ResponseEntity<ShipmentView> ship(@PathVariable UUID companyId, @PathVariable UUID id,
                                             @Valid @RequestBody ShipmentRequest body) {
        return respond(service.ship(companyId, id, body));
    }

    private static <T> ResponseEntity<T> respond(Posted<T> result) {
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(result.document());
    }
}
