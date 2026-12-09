package com.stanford.erp.identity;

import com.stanford.erp.identity.AccessDtos.PermissionView;
import com.stanford.erp.identity.AccessRepository.UserRow;
import com.stanford.erp.identity.PlatformAdminDtos.ProvisionRequest;
import com.stanford.erp.identity.PlatformAdminDtos.Provisioned;
import com.stanford.erp.identity.PlatformAdminDtos.TenantView;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.config.AppProperties;
import com.stanford.erp.platform.mail.EmailTemplates;
import com.stanford.erp.platform.mail.MailOutbox;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The platform control plane, kept small. Operators provision and suspend organizations; they gain no
 * access to an organization's data by doing so (they are not members, and no query here reads tenant rows).
 */
@Service
public class PlatformAdminService {

    private static final RowMapper<TenantView> TENANT = (rs, i) -> new TenantView(
            rs.getObject("id", UUID.class), rs.getString("slug"), rs.getString("name"), rs.getString("status"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant());

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AccessRepository access;
    private final AccountRepository accounts;
    private final TokenService tokens;
    private final MailOutbox mail;
    private final AuditService audit;
    private final AppProperties props;

    public PlatformAdminService(JdbcTemplate jdbc, TransactionTemplate tx, AccessRepository access,
                                AccountRepository accounts, TokenService tokens, MailOutbox mail,
                                AuditService audit, AppProperties props) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.access = access;
        this.accounts = accounts;
        this.tokens = tokens;
        this.mail = mail;
        this.audit = audit;
        this.props = props;
    }

    public boolean isOperator(UUID userId) {
        List<Boolean> found = jdbc.query(
                "select platform_operator from identity.users where id = ? and status = 'ACTIVE'",
                (rs, i) -> rs.getBoolean(1), userId);
        return !found.isEmpty() && found.get(0);
    }

    public void requireOperator(UUID userId) {
        if (!isOperator(userId)) {
            throw new BusinessRuleException(HttpStatus.FORBIDDEN, "forbidden");
        }
    }

    public List<TenantView> listTenants(UUID operatorId) {
        requireOperator(operatorId);
        return jdbc.query("select id, slug, name, status, created_at from platform.tenants order by created_at desc",
                TENANT);
    }

    /**
     * One transaction: the tenant, its Tenant Admin role, its first administrator and the audit event all
     * commit together or not at all. The tenant id is chosen up front so the database context (RLS) can be
     * set to the new tenant before its first row is written.
     */
    public Provisioned provision(UUID operatorId, ProvisionRequest r) {
        requireOperator(operatorId);
        String email = r.adminEmail().trim().toLowerCase(Locale.ROOT);
        UUID tenantId = UUID.randomUUID();
        return ContextHolder.callWith(new RequestContext(operatorId, tenantId, null),
                () -> tx.execute(status -> doProvision(tenantId, operatorId, r.name().trim(), r.slug(), email)));
    }

    private Provisioned doProvision(UUID tenantId, UUID operatorId, String name, String slug, String email) {
        jdbc.update("insert into platform.tenants (id, slug, name, status) values (?, ?, ?, 'ACTIVE')",
                tenantId, slug, name);

        UUID roleId = access.insertSystemRole(tenantId, "Tenant Admin",
                "Full access to everything in this organization. Managed by the platform.");
        Set<String> everything = access.catalogue().stream().map(PermissionView::code)
                .collect(Collectors.toCollection(TreeSet::new));
        access.replaceRolePermissions(tenantId, roleId, everything);

        audit.record("tenant.provisioned", "tenant", tenantId, null,
                AuditService.summary(null, AuditService.details("name", name, "slug", slug)));

        Optional<UserRow> existing = access.findActiveUserByEmail(email);
        if (existing.isPresent()) {
            UUID membershipId = access.insertMembership(tenantId, existing.get().id());
            access.replaceMemberRoles(tenantId, membershipId, Set.of(roleId));
            audit.record("membership.added", "membership", membershipId, null, AuditService.summary(null,
                    AuditService.details("userId", existing.get().id(), "displayName", existing.get().displayName(),
                            "roles", List.of("Tenant Admin"))));
            return new Provisioned(tenantId, slug, name, email, "ADDED");
        }

        String token = tokens.newOpaqueToken();
        UUID invitationId = accounts.insertInvitation(tenantId, email, TokenService.hash(token), operatorId,
                Instant.now().plus(props.invitations().ttl()));
        accounts.replaceInvitationRoles(tenantId, invitationId, Set.of(roleId));
        audit.record("invitation.created", "invitation", invitationId, null, AuditService.summary(null,
                AuditService.details("email", email, "roles", List.of("Tenant Admin"))));
        mail.queue(EmailTemplates.invitation(email, name, accounts.userDisplayName(operatorId),
                props.publicUrl() + "/accept-invite#token=" + token, props.invitations().ttl()));
        return new Provisioned(tenantId, slug, name, email, "INVITED");
    }

    public TenantView setStatus(UUID operatorId, UUID tenantId, String newStatus) {
        requireOperator(operatorId);
        // Run under the tenant's context so the event lands in that organization's own audit trail.
        return ContextHolder.callWith(new RequestContext(operatorId, tenantId, null), () -> tx.execute(status -> {
            int updated = jdbc.update("update platform.tenants set status = ?, updated_at = now(), "
                    + "version = version + 1 where id = ?", newStatus, tenantId);
            if (updated == 0) {
                throw new BusinessRuleException(HttpStatus.NOT_FOUND, "not_found");
            }
            audit.record("ACTIVE".equals(newStatus) ? "tenant.reactivated" : "tenant.suspended", "tenant",
                    tenantId, null, AuditService.summary(null, AuditService.details("status", newStatus)));
            return jdbc.queryForObject("select id, slug, name, status, created_at from platform.tenants where id = ?",
                    TENANT, tenantId);
        }));
    }
}