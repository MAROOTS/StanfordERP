package com.stanford.erp.identity;

import com.stanford.erp.identity.AccessDtos.AddMemberRequest;
import com.stanford.erp.identity.AccessDtos.MemberRolesRequest;
import com.stanford.erp.identity.AccessDtos.MemberStatusRequest;
import com.stanford.erp.identity.AccessDtos.MemberView;
import com.stanford.erp.identity.AccessDtos.PermissionView;
import com.stanford.erp.identity.AccessDtos.RoleRef;
import com.stanford.erp.identity.AccessDtos.RoleRequest;
import com.stanford.erp.identity.AccessDtos.RoleView;
import com.stanford.erp.identity.AccessRepository.MemberRow;
import com.stanford.erp.identity.AccessRepository.MembershipRow;
import com.stanford.erp.identity.AccessRepository.RoleRow;
import com.stanford.erp.identity.AccessRepository.UserRow;
import com.stanford.erp.platform.audit.AuditService;
import com.stanford.erp.platform.tenancy.ContextHolder;
import com.stanford.erp.platform.tenancy.RequestContext;
import com.stanford.erp.platform.web.BusinessRuleException;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccessAdminService {

    private record AdminCounts(int memberAdmins, int roleAdmins) {}

    private final AccessRepository repo;
    private final PermissionService permissions;
    private final AuditService audit;

    public AccessAdminService(AccessRepository repo, PermissionService permissions, AuditService audit) {
        this.repo = repo;
        this.permissions = permissions;
        this.audit = audit;
    }

    // ================= permissions & roles =================

    @Transactional(readOnly = true)
    public List<PermissionView> listPermissions() {
        ContextHolder.requireTenant();
        permissions.require(Permissions.ROLE_READ);
        return repo.catalogue();
    }

    @Transactional(readOnly = true)
    public List<RoleView> listRoles() {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(Permissions.ROLE_READ);
        Map<UUID, List<String>> perms = repo.permissionsByRole(ctx.tenantId());
        Map<UUID, Integer> counts = repo.memberCountsByRole(ctx.tenantId());
        return repo.listRoles(ctx.tenantId()).stream()
                .map(r -> new RoleView(r.id(), r.name(), r.description(), r.system(),
                        perms.getOrDefault(r.id(), List.of()), counts.getOrDefault(r.id(), 0)))
                .toList();
    }

    @Transactional
    public RoleView createRole(RoleRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(Permissions.ROLE_MANAGE);

        Set<String> codes = checkedPermissions(r.permissions());
        requireHolds(codes);

        String name = r.name().trim();
        String description = blankToNull(r.description());
        UUID id = repo.insertRole(tenant, name, description);
        repo.replaceRolePermissions(tenant, id, codes);

        audit.record("role.created", "role", id, null,
                AuditService.summary(null, roleSummary(name, description, codes)));
        return new RoleView(id, name, description, false, List.copyOf(codes), 0);
    }

    @Transactional
    public RoleView updateRole(UUID id, RoleRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(Permissions.ROLE_MANAGE);

        RoleRow role = repo.findRole(tenant, id).orElseThrow(AccessAdminService::notFound);
        if (role.system()) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "system_role");
        }

        Set<String> before = repo.permissionsOfRole(tenant, id);
        Set<String> after = checkedPermissions(r.permissions());
        requireHolds(symmetricDifference(before, after)); // you cannot add OR strip what you could not grant

        AdminCounts counts = adminCounts(tenant);
        String name = r.name().trim();
        String description = blankToNull(r.description());
        repo.updateRole(tenant, id, name, description);
        repo.replaceRolePermissions(tenant, id, after);
        ensureAdminsRemain(tenant, counts);

        audit.record("role.updated", "role", id, null, AuditService.summary(
                roleSummary(role.name(), role.description(), before), roleSummary(name, description, after)));
        return new RoleView(id, name, description, false, List.copyOf(after), repo.countAssignments(tenant, id));
    }

    @Transactional
    public void deleteRole(UUID id) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(Permissions.ROLE_MANAGE);

        RoleRow role = repo.findRole(tenant, id).orElseThrow(AccessAdminService::notFound);
        if (role.system()) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "system_role");
        }
        if (repo.countAssignments(tenant, id) > 0) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "role_in_use");
        }
        Set<String> codes = repo.permissionsOfRole(tenant, id);
        repo.deleteRole(tenant, id);
        audit.record("role.deleted", "role", id, null,
                AuditService.summary(roleSummary(role.name(), role.description(), codes), null));
    }

    // ================= members =================

    @Transactional(readOnly = true)
    public List<MemberView> listMembers() {
        RequestContext ctx = ContextHolder.requireTenant();
        permissions.require(Permissions.MEMBER_READ);
        Map<UUID, List<RoleRef>> roles = repo.memberRoles(ctx.tenantId());
        return repo.listMembers(ctx.tenantId()).stream()
                .map(m -> toView(m, roles.getOrDefault(m.membershipId(), List.of())))
                .toList();
    }

    @Transactional
    public MemberView addMember(AddMemberRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(Permissions.MEMBER_MANAGE);

        UserRow user = repo.findActiveUserByEmail(r.email().trim())
                .orElseThrow(() -> new BusinessRuleException(HttpStatus.NOT_FOUND, "user_not_found"));
        Map<UUID, String> roles = checkedRoles(tenant, r.roleIds());
        requireHolds(repo.permissionsOfRoles(tenant, roles.keySet()));

        UUID membershipId;
        Optional<MembershipRow> existing = repo.findMembershipByUser(tenant, user.id());
        if (existing.isPresent()) {
            if (!"REMOVED".equals(existing.get().status())) {
                throw new BusinessRuleException(HttpStatus.CONFLICT, "already_member");
            }
            membershipId = existing.get().id();
            repo.setMembershipStatus(tenant, membershipId, "ACTIVE");
        } else {
            membershipId = repo.insertMembership(tenant, user.id());
        }
        repo.replaceMemberRoles(tenant, membershipId, roles.keySet());

        audit.record("membership.added", "membership", membershipId, null, AuditService.summary(null,
                map("userId", user.id(), "displayName", user.displayName(), "roles", sortedNames(roles.values()))));
        return memberView(tenant, membershipId);
    }

    @Transactional
    public MemberView setMemberRoles(UUID membershipId, MemberRolesRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(Permissions.MEMBER_MANAGE);

        MemberRow member = activeOrSuspended(tenant, membershipId);
        assertCanManage(tenant, membershipId);

        Map<UUID, String> newRoles = checkedRoles(tenant, r.roleIds());
        List<RoleRef> oldRoles = repo.rolesOfMembership(tenant, membershipId);
        Set<UUID> oldIds = oldRoles.stream().map(RoleRef::id).collect(Collectors.toSet());
        requireHolds(repo.permissionsOfRoles(tenant, symmetricDifference(oldIds, newRoles.keySet())));

        AdminCounts counts = adminCounts(tenant);
        repo.replaceMemberRoles(tenant, membershipId, newRoles.keySet());
        ensureAdminsRemain(tenant, counts);

        audit.record("membership.roles_changed", "membership", membershipId, null, AuditService.summary(
                map("userId", member.userId(), "roles", sortedNames(oldRoles.stream().map(RoleRef::name).toList())),
                map("userId", member.userId(), "roles", sortedNames(newRoles.values()))));
        return memberView(tenant, membershipId);
    }

    @Transactional
    public MemberView setMemberStatus(UUID membershipId, MemberStatusRequest r) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(Permissions.MEMBER_MANAGE);

        MemberRow member = activeOrSuspended(tenant, membershipId);
        assertCanManage(tenant, membershipId);

        AdminCounts counts = adminCounts(tenant);
        repo.setMembershipStatus(tenant, membershipId, r.status());
        ensureAdminsRemain(tenant, counts);

        String action = "ACTIVE".equals(r.status()) ? "membership.reactivated" : "membership.suspended";
        audit.record(action, "membership", membershipId, null, AuditService.summary(
                map("userId", member.userId(), "status", member.status()),
                map("userId", member.userId(), "status", r.status())));
        return memberView(tenant, membershipId);
    }

    @Transactional
    public void removeMember(UUID membershipId) {
        RequestContext ctx = ContextHolder.requireTenant();
        UUID tenant = ctx.tenantId();
        permissions.require(Permissions.MEMBER_MANAGE);

        MemberRow member = activeOrSuspended(tenant, membershipId);
        assertCanManage(tenant, membershipId);

        AdminCounts counts = adminCounts(tenant);
        repo.replaceMemberRoles(tenant, membershipId, Set.of());
        repo.setMembershipStatus(tenant, membershipId, "REMOVED");
        ensureAdminsRemain(tenant, counts);

        audit.record("membership.removed", "membership", membershipId, null,
                AuditService.summary(map("userId", member.userId(), "displayName", member.displayName()), null));
    }

    // ================= rules =================

    /** You can only grant (or strip) permissions you hold yourself. */
    private void requireHolds(Collection<String> codes) {
        if (!permissions.currentCodes().containsAll(codes)) {
            throw new BusinessRuleException(HttpStatus.FORBIDDEN, "cannot_grant");
        }
    }

    /** You cannot change a member who holds more access than you do. */
    private void assertCanManage(UUID tenant, UUID membershipId) {
        if (!permissions.currentCodes().containsAll(repo.permissionsOfMembership(tenant, membershipId))) {
            throw new BusinessRuleException(HttpStatus.FORBIDDEN, "cannot_manage");
        }
    }

    private AdminCounts adminCounts(UUID tenant) {
        return new AdminCounts(
                repo.countActiveHolders(tenant, Permissions.MEMBER_MANAGE),
                repo.countActiveHolders(tenant, Permissions.ROLE_MANAGE));
    }

    /** Runs AFTER the change, inside the same transaction: throwing rolls the whole change back. */
    private void ensureAdminsRemain(UUID tenant, AdminCounts before) {
        AdminCounts after = adminCounts(tenant);
        boolean lostMemberAdmins = before.memberAdmins() > 0 && after.memberAdmins() == 0;
        boolean lostRoleAdmins = before.roleAdmins() > 0 && after.roleAdmins() == 0;
        if (lostMemberAdmins || lostRoleAdmins) {
            throw new BusinessRuleException(HttpStatus.CONFLICT, "last_admin");
        }
    }

    private Set<String> checkedPermissions(Set<String> requested) {
        Set<String> catalogue = repo.catalogue().stream().map(PermissionView::code).collect(Collectors.toSet());
        if (!catalogue.containsAll(requested)) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "unknown_permission");
        }
        return new TreeSet<>(requested);
    }

    private Map<UUID, String> checkedRoles(UUID tenant, Set<UUID> requested) {
        Set<UUID> ids = requested == null ? Set.of() : requested;
        Map<UUID, String> found = repo.rolesByIds(tenant, ids);
        if (found.size() != ids.size()) {
            throw new BusinessRuleException(HttpStatus.BAD_REQUEST, "unknown_role");
        }
        return found;
    }

    private MemberRow activeOrSuspended(UUID tenant, UUID membershipId) {
        return repo.findMember(tenant, membershipId).orElseThrow(AccessAdminService::notFound);
    }

    // ================= helpers =================

    private MemberView memberView(UUID tenant, UUID membershipId) {
        MemberRow row = repo.findMember(tenant, membershipId).orElseThrow(AccessAdminService::notFound);
        return toView(row, repo.rolesOfMembership(tenant, membershipId));
    }

    private static MemberView toView(MemberRow m, List<RoleRef> roles) {
        return new MemberView(m.membershipId(), m.userId(), m.email(), m.displayName(), m.status(), roles);
    }

    private static BusinessRuleException notFound() {
        return new BusinessRuleException(HttpStatus.NOT_FOUND, "not_found");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static List<String> sortedNames(Collection<String> names) {
        return names.stream().sorted().toList();
    }

    private static Map<String, Object> roleSummary(String name, String description, Collection<String> codes) {
        return map("name", name, "description", description, "permissions", List.copyOf(new TreeSet<>(codes)));
    }

    private static Map<String, Object> map(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    private static <T> Set<T> symmetricDifference(Set<T> a, Set<T> b) {
        Set<T> out = new HashSet<>(a);
        out.addAll(b);
        Set<T> common = new HashSet<>(a);
        common.retainAll(b);
        out.removeAll(common);
        return out;
    }
}