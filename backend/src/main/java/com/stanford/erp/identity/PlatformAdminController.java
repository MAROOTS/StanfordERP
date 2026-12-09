package com.stanford.erp.identity;

import com.stanford.erp.identity.PlatformAdminDtos.ProvisionRequest;
import com.stanford.erp.identity.PlatformAdminDtos.Provisioned;
import com.stanford.erp.identity.PlatformAdminDtos.TenantStatusRequest;
import com.stanford.erp.identity.PlatformAdminDtos.TenantView;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/platform")
public class PlatformAdminController {

    private final PlatformAdminService service;

    public PlatformAdminController(PlatformAdminService service) {
        this.service = service;
    }

    /** Lets the UI know whether to show the platform console. Any signed-in user may ask about themselves. */
    @GetMapping("/status")
    public Map<String, Object> status(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("operator", service.isOperator(UUID.fromString(jwt.getSubject())));
    }

    @GetMapping("/tenants")
    public List<TenantView> list(@AuthenticationPrincipal Jwt jwt) {
        return service.listTenants(UUID.fromString(jwt.getSubject()));
    }

    @PostMapping("/tenants")
    public ResponseEntity<Provisioned> provision(@AuthenticationPrincipal Jwt jwt,
                                                 @Valid @RequestBody ProvisionRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.provision(UUID.fromString(jwt.getSubject()), body));
    }

    @PutMapping("/tenants/{id}/status")
    public TenantView setStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                @Valid @RequestBody TenantStatusRequest body) {
        return service.setStatus(UUID.fromString(jwt.getSubject()), id, body.status());
    }
}