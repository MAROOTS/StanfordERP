package com.stanford.erp.identity;

import com.stanford.erp.platform.security.PermissionChecker;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PermissionService implements PermissionChecker {

    private final JdbcTemplate jdbc;

    public PermissionService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @Transactional matters: it makes the transaction manager apply the tenant context, so RLS lets us read. */
    @Transactional(readOnly = true)
    public Set<String> currentCodes() {
        RequestContext ctx = ContextHolder.get();
        if (ctx == null || ctx.membershipId() == null) {
            throw new AccessDeniedException("no verified membership");
        }
        return new TreeSet<>(jdbc.queryForList("""
                select distinct rp.permission_code
                from identity.membership_roles mr
                join identity.role_permissions rp
                  on rp.tenant_id = mr.tenant_id and rp.role_id = mr.role_id
                where mr.membership_id = ?
                """, String.class, ctx.membershipId()));
    }

    @Override
    @Transactional(readOnly = true)
    public void require(String permissionCode) {
        if (!currentCodes().contains(permissionCode)) {
            throw new AccessDeniedException("missing permission " + permissionCode);
        }
    }
}