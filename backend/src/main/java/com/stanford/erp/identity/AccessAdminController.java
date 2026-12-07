package com.stanford.erp.identity;

import com.stanford.erp.identity.AccessDtos.AddMemberRequest;
import com.stanford.erp.identity.AccessDtos.MemberRolesRequest;
import com.stanford.erp.identity.AccessDtos.MemberStatusRequest;
import com.stanford.erp.identity.AccessDtos.MemberView;
import com.stanford.erp.identity.AccessDtos.PermissionView;
import com.stanford.erp.identity.AccessDtos.RoleRequest;
import com.stanford.erp.identity.AccessDtos.RoleView;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class AccessAdminController {

    private final AccessAdminService service;

    public AccessAdminController(AccessAdminService service) {
        this.service = service;
    }

    @GetMapping("/permissions")
    public List<PermissionView> permissions() {
        return service.listPermissions();
    }

    @GetMapping("/roles")
    public List<RoleView> roles() {
        return service.listRoles();
    }

    @PostMapping("/roles")
    public ResponseEntity<RoleView> createRole(@Valid @RequestBody RoleRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createRole(body));
    }

    @PutMapping("/roles/{id}")
    public RoleView updateRole(@PathVariable UUID id, @Valid @RequestBody RoleRequest body) {
        return service.updateRole(id, body);
    }

    @DeleteMapping("/roles/{id}")
    public ResponseEntity<Void> deleteRole(@PathVariable UUID id) {
        service.deleteRole(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/members")
    public List<MemberView> members() {
        return service.listMembers();
    }

    @PostMapping("/members")
    public ResponseEntity<MemberView> addMember(@Valid @RequestBody AddMemberRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.addMember(body));
    }

    @PutMapping("/members/{id}/roles")
    public MemberView setRoles(@PathVariable UUID id, @Valid @RequestBody MemberRolesRequest body) {
        return service.setMemberRoles(id, body);
    }

    @PutMapping("/members/{id}/status")
    public MemberView setStatus(@PathVariable UUID id, @Valid @RequestBody MemberStatusRequest body) {
        return service.setMemberStatus(id, body);
    }

    @DeleteMapping("/members/{id}")
    public ResponseEntity<Void> removeMember(@PathVariable UUID id) {
        service.removeMember(id);
        return ResponseEntity.noContent().build();
    }
}