package com.stanford.erp.identity;

import com.stanford.erp.identity.AccountDtos.InvitationPreview;
import com.stanford.erp.identity.AccountRepository.InvitationRow;
import com.stanford.erp.identity.AuthDtos.ClientInfo;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Public flow: the caller has a secret link but no session. Step 1 finds the invitation through the token-only
 * RLS policy. Step 2 runs under that invitation's tenant, re-checks it under a row lock, and creates the account.
 */
@Service
public class InvitationAcceptService {

    private final AccountRepository accounts;
    private final AccessRepository access;
    private final IdentityRepository identity;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final TransactionTemplate tx;

    public InvitationAcceptService(AccountRepository accounts, AccessRepository access, IdentityRepository identity,
                                   PasswordEncoder encoder, AuditService audit, TransactionTemplate tx) {
        this.accounts = accounts;
        this.access = access;
        this.identity = identity;
        this.encoder = encoder;
        this.audit = audit;
        this.tx = tx;
    }

    public InvitationPreview preview(String token) {
        InvitationRow invitation = lookup(token);
        return new InvitationPreview(invitation.email(), accounts.tenantName(invitation.tenantId()),
                accounts.userDisplayName(invitation.invitedBy()), invitation.expiresAt());
    }

    public void accept(String token, String displayName, String password, ClientInfo client) {
        InvitationRow invitation = lookup(token);
        String name = displayName.trim();
        PasswordPolicy.check(password, invitation.email(), name);
        String passwordHash = encoder.encode(password);   // slow by design, so done outside any transaction

        ContextHolder.runWith(new RequestContext(null, invitation.tenantId(), null),
                () -> tx.executeWithoutResult(status -> complete(invitation, name, passwordHash, client)));
    }

    private InvitationRow lookup(String token) {
        String hash = TokenService.hash(token);
        InvitationRow invitation = tx.execute(status -> {
            accounts.useInviteToken(hash);
            return accounts.findInvitationByTokenHash(hash).orElse(null);
        });
        if (invitation == null || !"PENDING".equals(invitation.status())
                || invitation.expiresAt().isBefore(Instant.now())) {
            throw invalidLink();
        }
        return invitation;
    }

    private void complete(InvitationRow seen, String displayName, String passwordHash, ClientInfo client) {
        // Re-check under a row lock: it may have been revoked, resent, expired or accepted since the lookup.
        InvitationRow invitation = accounts.lockInvitation(seen.tenantId(), seen.id()).orElseThrow(
                InvitationAcceptService::invalidLink);
        if (!"PENDING".equals(invitation.status()) || invitation.expiresAt().isBefore(Instant.now())
                || !invitation.tokenHash().equals(seen.tokenHash())) {
            throw invalidLink();
        }
        if (accounts.userExists(invitation.email())) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "already_registered");
        }

        UUID tenant = invitation.tenantId();
        UUID userId = accounts.insertUser(invitation.email(), displayName, passwordHash);
        UUID membershipId = access.insertMembership(tenant, userId);
        access.replaceMemberRoles(tenant, membershipId, accounts.invitationRoleIds(tenant, invitation.id()));
        accounts.markInvitationAccepted(tenant, invitation.id(), userId);

        // The audit actor is the person who just joined.
        ContextHolder.runWith(new RequestContext(userId, tenant, membershipId), () ->
                audit.record("invitation.accepted", "invitation", invitation.id(), null, AuditService.summary(null,
                        AuditService.details("userId", userId, "membershipId", membershipId,
                                "email", invitation.email()))));
        identity.insertLoginEvent(userId, invitation.email(), "ACCOUNT_CREATED", true,
                client.ip(), client.userAgent());
    }

    private static BusinessRuleException invalidLink() {
        return new BusinessRuleException(HttpStatus.BAD_REQUEST, "invalid_link");
    }
}