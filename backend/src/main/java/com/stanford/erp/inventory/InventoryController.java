package com.stanford.erp.inventory;

import com.stanford.erp.inventory.InventoryDtos.CategoryRequest;
import com.stanford.erp.inventory.InventoryDtos.CategoryView;
import com.stanford.erp.inventory.InventoryDtos.DefaultsResult;
import com.stanford.erp.inventory.InventoryDtos.ProductCreateRequest;
import com.stanford.erp.inventory.InventoryDtos.ProductPage;
import com.stanford.erp.inventory.InventoryDtos.ProductUpdateRequest;
import com.stanford.erp.inventory.InventoryDtos.ProductView;
import com.stanford.erp.inventory.InventoryDtos.UomCreateRequest;
import com.stanford.erp.inventory.InventoryDtos.UomUpdateRequest;
import com.stanford.erp.inventory.InventoryDtos.UomView;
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

@RestController
@RequestMapping("/api/v1")
public class InventoryController {

    private final InventoryService service;

    public InventoryController(InventoryService service) {
        this.service = service;
    }

    @GetMapping("/units-of-measure")
    public List<UomView> units() {
        return service.listUnits();
    }

    @PostMapping("/units-of-measure")
    public ResponseEntity<UomView> createUnit(@Valid @RequestBody UomCreateRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createUnit(body));
    }

    @PutMapping("/units-of-measure/{id}")
    public UomView updateUnit(@PathVariable UUID id, @Valid @RequestBody UomUpdateRequest body) {
        return service.updateUnit(id, body);
    }

    @PostMapping("/units-of-measure/defaults")
    public DefaultsResult defaults() {
        return service.addDefaultUnits();
    }

    @GetMapping("/companies/{companyId}/product-categories")
    public List<CategoryView> categories(@PathVariable UUID companyId) {
        return service.listCategories(companyId);
    }

    @PostMapping("/companies/{companyId}/product-categories")
    public ResponseEntity<CategoryView> createCategory(@PathVariable UUID companyId,
                                                       @Valid @RequestBody CategoryRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createCategory(companyId, body));
    }

    @GetMapping("/companies/{companyId}/products")
    public ProductPage products(@PathVariable UUID companyId,
                                @RequestParam(required = false) String q,
                                @RequestParam(defaultValue = "ACTIVE") String status,
                                @RequestParam(required = false) UUID categoryId,
                                @RequestParam(defaultValue = "0") int page,
                                @RequestParam(defaultValue = "25") int size) {
        return service.listProducts(companyId, q, status, categoryId, page, size);
    }

    @PostMapping("/companies/{companyId}/products")
    public ResponseEntity<ProductView> createProduct(@PathVariable UUID companyId,
                                                     @Valid @RequestBody ProductCreateRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createProduct(companyId, body));
    }

    @PutMapping("/companies/{companyId}/products/{id}")
    public ProductView updateProduct(@PathVariable UUID companyId, @PathVariable UUID id,
                                     @Valid @RequestBody ProductUpdateRequest body) {
        return service.updateProduct(companyId, id, body);
    }
}