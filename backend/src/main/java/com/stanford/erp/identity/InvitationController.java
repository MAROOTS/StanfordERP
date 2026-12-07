package com.stanford.erp.identity;

import com.stanford.erp.identity.AccountDtos.InvitationView;
import com.stanford.erp.identity.AccountDtos.InviteRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/invitations")
public class InvitationController {

    private final InvitationAdminService service;

    public InvitationController(InvitationAdminService service) {
        this.service = service;
    }

    @GetMapping
    public List<InvitationView> list() {
        return service.list();
    }

    @PostMapping
    public ResponseEntity<InvitationView> create(@Valid @RequestBody InviteRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(body));
    }

    @PostMapping("/{id}/resend")
    public InvitationView resend(@PathVariable UUID id) {
        return service.resend(id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> revoke(@PathVariable UUID id) {
        service.revoke(id);
        return ResponseEntity.noContent().build();
    }
}