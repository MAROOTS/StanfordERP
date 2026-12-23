package com.stanford.erp.sales;

import com.stanford.erp.sales.CustomerDtos.CustomerCreateRequest;
import com.stanford.erp.sales.CustomerDtos.CustomerUpdateRequest;
import com.stanford.erp.sales.CustomerDtos.CustomerView;
import com.stanford.erp.sales.CustomerDtos.Page;
import com.stanford.erp.sales.CustomerDtos.PriceListCreateRequest;
import com.stanford.erp.sales.CustomerDtos.PriceListUpdateRequest;
import com.stanford.erp.sales.CustomerDtos.PriceListView;
import com.stanford.erp.sales.CustomerDtos.PriceRequest;
import com.stanford.erp.sales.CustomerDtos.PriceView;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/companies/{companyId}")
public class CustomerController {

    private final CustomerService service;

    public CustomerController(CustomerService service) {
        this.service = service;
    }

    @GetMapping("/customers")
    public Page<CustomerView> list(@PathVariable UUID companyId, @RequestParam(required = false) String q,
                                   @RequestParam(defaultValue = "ACTIVE") String status,
                                   @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return service.list(companyId, q, status, page, size);
    }

    @PostMapping("/customers")
    @ResponseStatus(HttpStatus.CREATED)
    public CustomerView create(@PathVariable UUID companyId, @Valid @RequestBody CustomerCreateRequest body) {
        return service.create(companyId, body);
    }

    @PutMapping("/customers/{id}")
    public CustomerView update(@PathVariable UUID companyId, @PathVariable UUID id,
                               @Valid @RequestBody CustomerUpdateRequest body) {
        return service.update(companyId, id, body);
    }

    @GetMapping("/price-lists")
    public List<PriceListView> priceLists(@PathVariable UUID companyId) {
        return service.priceLists(companyId);
    }

    @PostMapping("/price-lists")
    @ResponseStatus(HttpStatus.CREATED)
    public PriceListView createPriceList(@PathVariable UUID companyId, @Valid @RequestBody PriceListCreateRequest body) {
        return service.createPriceList(companyId, body);
    }

    @PutMapping("/price-lists/{id}")
    public PriceListView updatePriceList(@PathVariable UUID companyId, @PathVariable UUID id,
                                         @Valid @RequestBody PriceListUpdateRequest body) {
        return service.updatePriceList(companyId, id, body);
    }

    @GetMapping("/price-lists/{id}/prices")
    public Page<PriceView> prices(@PathVariable UUID companyId, @PathVariable UUID id,
                                  @RequestParam(required = false) String q,
                                  @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return service.prices(companyId, id, q, page, size);
    }

    @PutMapping("/price-lists/{id}/prices/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setPrice(@PathVariable UUID companyId, @PathVariable UUID id, @PathVariable UUID productId,
                         @Valid @RequestBody PriceRequest body) {
        service.setPrice(companyId, id, productId, body.unitPrice());
    }

    @DeleteMapping("/price-lists/{id}/prices/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePrice(@PathVariable UUID companyId, @PathVariable UUID id, @PathVariable UUID productId) {
        service.removePrice(companyId, id, productId);
    }
}
