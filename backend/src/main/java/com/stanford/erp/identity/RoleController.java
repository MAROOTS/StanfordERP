package com.stanford.erp.identity;

import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/roles")
public class RoleController {

    private final RoleQueryService roles;
    private final PermissionService permissions;

    public RoleController(RoleQueryService roles, PermissionService permissions) {
        this.roles = roles;
        this.permissions = permissions;
    }

    @GetMapping
    public ResponseEntity<?> list() {
        RequestContext ctx = ContextHolder.get();
        if (ctx == null || ctx.tenantId() == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "tenant_required"));
        }
        permissions.require(Permissions.ROLE_READ);
        return ResponseEntity.ok(roles.list(ctx.tenantId()));
    }
}