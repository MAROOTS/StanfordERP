package com.stanford.erp.procurement;

import com.stanford.erp.procurement.SupplierDtos.SupplierCreateRequest;
import com.stanford.erp.procurement.SupplierDtos.SupplierPage;
import com.stanford.erp.procurement.SupplierDtos.SupplierUpdateRequest;
import com.stanford.erp.procurement.SupplierDtos.SupplierView;
import jakarta.validation.Valid;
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

@RestController
@RequestMapping("/api/v1/companies/{companyId}/suppliers")
public class SupplierController {

    private final SupplierService service;

    public SupplierController(SupplierService service) {
        this.service = service;
    }

    @GetMapping
    public SupplierPage list(@PathVariable UUID companyId,
                             @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "ACTIVE") String status,
                             @RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "25") int size) {
        return service.list(companyId, q, status, page, size);
    }

    @PostMapping
    public ResponseEntity<SupplierView> create(@PathVariable UUID companyId,
                                               @Valid @RequestBody SupplierCreateRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(companyId, body));
    }

    @PutMapping("/{id}")
    public SupplierView update(@PathVariable UUID companyId, @PathVariable UUID id,
                               @Valid @RequestBody SupplierUpdateRequest body) {
        return service.update(companyId, id, body);
    }
}