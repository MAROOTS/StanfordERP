package com.stanford.erp.identity;

import com.stanford.erp.identity.AccountDtos.AcceptInvitationRequest;
import com.stanford.erp.identity.AccountDtos.InvitationPreview;
import com.stanford.erp.identity.AccountDtos.PasswordResetConfirm;
import com.stanford.erp.identity.AccountDtos.PasswordResetRequest;
import com.stanford.erp.identity.AccountDtos.TokenRequest;
import com.stanford.erp.identity.AuthDtos.ClientInfo;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints for people who hold a secret link but no session. */
@RestController
@RequestMapping("/api/v1/auth")
public class PublicAccountController {

    private final InvitationAcceptService invitations;
    private final PasswordResetService passwordReset;

    public PublicAccountController(InvitationAcceptService invitations, PasswordResetService passwordReset) {
        this.invitations = invitations;
        this.passwordReset = passwordReset;
    }

    @PostMapping("/invitations/preview")
    public InvitationPreview preview(@Valid @RequestBody TokenRequest body) {
        return invitations.preview(body.token());
    }

    @PostMapping("/invitations/accept")
    public ResponseEntity<Void> accept(@Valid @RequestBody AcceptInvitationRequest body, HttpServletRequest req) {
        invitations.accept(body.token(), body.displayName(), body.password(), ClientInfo.from(req));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password-reset/request")
    public ResponseEntity<Void> request(@Valid @RequestBody PasswordResetRequest body) {
        passwordReset.request(body.email());
        return ResponseEntity.accepted().build();   // 202 whether or not the account exists
    }

    @PostMapping("/password-reset/confirm")
    public ResponseEntity<Void> confirm(@Valid @RequestBody PasswordResetConfirm body, HttpServletRequest req) {
        passwordReset.confirm(body.token(), body.password(), ClientInfo.from(req));
        return ResponseEntity.noContent().build();
    }
}