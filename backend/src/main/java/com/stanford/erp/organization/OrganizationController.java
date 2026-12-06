package com.stanford.erp.organization;

import com.stanford.erp.organization.OrganizationDtos.CompanyRequest;
import com.stanford.erp.organization.OrganizationDtos.CompanyUpdateRequest;
import com.stanford.erp.organization.OrganizationDtos.CompanyView;
import com.stanford.erp.organization.OrganizationDtos.UnitRequest;
import com.stanford.erp.organization.OrganizationDtos.UnitView;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/companies")
public class OrganizationController {

    private final OrganizationService service;

    public OrganizationController(OrganizationService service) {
        this.service = service;
    }

    @GetMapping
    public List<CompanyView> list() {
        return service.listCompanies();
    }

    @PostMapping
    public ResponseEntity<CompanyView> create(@Valid @RequestBody CompanyRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createCompany(body));
    }

    @GetMapping("/{id}")
    public CompanyView get(@PathVariable UUID id) {
        return service.getCompany(id);
    }

    @PutMapping("/{id}")
    public CompanyView update(@PathVariable UUID id, @Valid @RequestBody CompanyUpdateRequest body) {
        return service.updateCompany(id, body);
    }

    /** kind: branches | departments | cost-centers | warehouses */
    @GetMapping("/{companyId}/{kind}")
    public List<UnitView> listUnits(@PathVariable UUID companyId, @PathVariable String kind) {
        return service.listUnits(companyId, UnitKind.fromPath(kind));
    }

    @PostMapping("/{companyId}/{kind}")
    public ResponseEntity<UnitView> createUnit(@PathVariable UUID companyId, @PathVariable String kind,
                                               @Valid @RequestBody UnitRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.createUnit(companyId, UnitKind.fromPath(kind), body));
    }
}