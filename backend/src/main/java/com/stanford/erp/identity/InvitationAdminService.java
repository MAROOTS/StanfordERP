package com.stanford.erp.identity;

import com.stanford.erp.identity.AccessDtos.RoleRef;
import com.stanford.erp.identity.AccountDtos.InvitationView;
import com.stanford.erp.identity.AccountDtos.InviteRequest;
import com.stanford.erp.identity.AccountRepository.InvitationListRow;
import com.stanford.erp.identity.AccountRepository.InvitationRow;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.config.AppProperties;
import com.stanford.erp.platform.mail.EmailTemplates;
import com.stanford.erp.platform.mail.MailOutbox;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InvitationAdminService {

    private final AccountRepository accounts;
    private final AccessRepository access;
    private final PermissionService permissions;
    private final TokenService tokens;
    private final AuditService audit;
    private final MailOutbox mail;
    private final AppProperties props;

    public InvitationAdminService(AccountRepository accounts, AccessRepository access, PermissionService permissions,
                                  TokenService tokens, AuditService audit, MailOutbox mail, AppProperties props) {
        this.accounts = accounts;
        this.access = access;
        this.permissions = permissions;
        this.tokens = tokens;
        this.audit = audit;
        this.mail = mail;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public List<InvitationView> list() {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(Permissions.MEMBER_READ);
        Map<UUID, List<RoleRef>> roles = accounts.invitationRoles(ctx.tenantId());
        return accounts.listPendingInvitations(ctx.tenantId()).stream()
                .map(row -> toView(row, roles.getOrDefault(row.id(), List.of())))
                .toList();
    }

    @Transactional
    public InvitationView create(InviteRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(Permissions.MEMBER_MANAGE);

        String email = r.email().trim().toLowerCase(Locale.ROOT);
        if (accounts.userExists(email)) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "already_registered");
        }
        accounts.revokeExpiredPending(tenant, email);
        if (accounts.hasPendingInvitation(tenant, email)) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "already_invited");
        }

        Set<UUID> requested = r.roleIds() == null ? Set.of() : r.roleIds();
        Map<UUID, String> roles = access.rolesByIds(tenant, requested);
        if (roles.size() != requested.size()) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "unknown_role");
        }
        // Same rule as adding a member: you can only hand out access you hold yourself.
        if (!permissions.currentCodes().containsAll(access.permissionsOfRoles(tenant, roles.keySet()))) {
            throw new BusinessRuleException(HttpStatus.FORBIDDEN, "cannot_grant");
        }

        String token = tokens.newOpaqueToken();
        UUID id = accounts.insertInvitation(tenant, email, TokenService.hash(token), ctx.userId(),
                Instant.now().plus(props.invitations().ttl()));
        accounts.replaceInvitationRoles(tenant, id, roles.keySet());

        audit.record("invitation.created", "invitation", id, null, AuditService.summary(null,
                AuditService.details("email", email, "roles", roles.values().stream().sorted().toList())));
        queueEmail(tenant, ctx.userId(), email, token);
        return view(tenant, id);
    }

    @Transactional
    public InvitationView resend(UUID id) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(Permissions.MEMBER_MANAGE);

        InvitationRow invitation = pending(tenant, id);
        if (accounts.userExists(invitation.email())) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "already_registered");
        }
        String token = tokens.newOpaqueToken();   // the old link stops working
        accounts.rotateInvitationToken(tenant, id, TokenService.hash(token),
                Instant.now().plus(props.invitations().ttl()));

        audit.record("invitation.resent", "invitation", id, null,
                AuditService.summary(null, AuditService.details("email", invitation.email())));
        queueEmail(tenant, ctx.userId(), invitation.email(), token);
        return view(tenant, id);
    }

    @Transactional
    public void revoke(UUID id) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(Permissions.MEMBER_MANAGE);

        InvitationRow invitation = pending(tenant, id);
        accounts.revokeInvitation(tenant, id);
        audit.record("invitation.revoked", "invitation", id, null,
                AuditService.summary(AuditService.details("email", invitation.email()), null));
    }

    private InvitationRow pending(UUID tenant, UUID id) {
        return accounts.findInvitation(tenant, id)
                .filter(i -> "PENDING".equals(i.status()))
                .orElseThrow(() -> new BusinessRuleException(HttpStatus.NOT_FOUND, "not_found"));
    }

    private void queueEmail(UUID tenant, UUID inviterId, String email, String token) {
        String link = props.publicUrl() + "/accept-invite#token=" + token;
        mail.queue(EmailTemplates.invitation(email, accounts.tenantName(tenant), accounts.userDisplayName(inviterId),
                link, props.invitations().ttl()));
    }

    private InvitationView view(UUID tenant, UUID id) {
        InvitationListRow row = accounts.findPendingInvitation(tenant, id)
                .orElseThrow(() -> new BusinessRuleException(HttpStatus.NOT_FOUND, "not_found"));
        return toView(row, accounts.invitationRoles(tenant).getOrDefault(id, List.of()));
    }

    private static InvitationView toView(InvitationListRow row, List<RoleRef> roles) {
        return new InvitationView(row.id(), row.email(), roles, row.invitedBy(), row.createdAt(),
                row.expiresAt(), row.expiresAt().isBefore(Instant.now()));
    }
}