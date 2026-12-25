package com.stanford.erp.inventory;

import com.stanford.erp.inventory.StockDtos.Paged;
import com.stanford.erp.inventory.ValuationDtos.RevaluationRequest;
import com.stanford.erp.inventory.ValuationDtos.ValuationPage;
import com.stanford.erp.inventory.ValuationDtos.ValueEntryView;
import com.stanford.erp.inventory.ValuationDtos.ValueReconciliation;
import com.stanford.erp.inventory.ValuationDtos.ValueView;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/companies/{companyId}/stock/valuation")
public class ValuationController {

    private final ValuationService service;

    public ValuationController(ValuationService service) {
        this.service = service;
    }

    @GetMapping
    public ValuationPage list(@PathVariable UUID companyId, @RequestParam(required = false) String q,
                              @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return service.list(companyId, q, page, size);
    }

    @GetMapping("/reconciliation")
    public ValueReconciliation reconciliation(@PathVariable UUID companyId) {
        return service.reconcile(companyId);
    }

    @GetMapping("/{productId}/entries")
    public Paged<ValueEntryView> entries(@PathVariable UUID companyId, @PathVariable UUID productId,
                                         @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return service.entries(companyId, productId, page, size);
    }

    @PostMapping("/{productId}/revaluation")
    public ValueView revalue(@PathVariable UUID companyId, @PathVariable UUID productId,
                             @Valid @RequestBody RevaluationRequest body) {
        return service.revalue(companyId, productId, body);
    }
}
