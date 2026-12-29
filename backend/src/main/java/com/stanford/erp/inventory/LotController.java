package com.stanford.erp.inventory;

import com.stanford.erp.inventory.LotDtos.ExpiryRequest;
import com.stanford.erp.inventory.LotDtos.LotChoice;
import com.stanford.erp.inventory.LotDtos.LotView;
import com.stanford.erp.inventory.StockDtos.Paged;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/companies/{companyId}/stock/lots")
public class LotController {

    private final LotService service;

    public LotController(LotService service) {
        this.service = service;
    }

    /** expiringWithin: days from today; -1 for what has expired already. */
    @GetMapping
    public Paged<LotView> list(@PathVariable UUID companyId,
                               @RequestParam(required = false) UUID warehouseId,
                               @RequestParam(required = false) String q,
                               @RequestParam(required = false) Integer expiringWithin,
                               @RequestParam(defaultValue = "0") int page,
                               @RequestParam(defaultValue = "25") int size) {
        return service.list(companyId, warehouseId, q, expiringWithin, page, size);
    }

    @GetMapping("/choices")
    public List<LotChoice> choices(@PathVariable UUID companyId, @RequestParam UUID warehouseId, @RequestParam UUID productId) {
        return service.choices(companyId, warehouseId, productId);
    }

    @PutMapping("/{lotId}/expiry")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeExpiry(@PathVariable UUID companyId, @PathVariable UUID lotId, @Valid @RequestBody ExpiryRequest body) {
        service.changeExpiry(companyId, lotId, body);
    }
}
