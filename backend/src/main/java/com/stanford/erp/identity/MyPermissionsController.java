package com.stanford.erp.identity;

import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me")
public class MyPermissionsController {

    private final PermissionService permissions;

    public MyPermissionsController(PermissionService permissions) {
        this.permissions = permissions;
    }

    @GetMapping("/permissions")
    public ResponseEntity<?> permissions() {
        RequestContext ctx = ContextHolder.get();
        if (ctx == null || ctx.tenantId() == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "tenant_required"));
        }
        return ResponseEntity.ok(Map.of("permissions", permissions.currentCodes()));
    }
}