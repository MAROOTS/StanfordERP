package com.stanford.erp.identity;

import com.stanford.erp.identity.AccessDtos.RoleRef;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {

    public record InvitationRow(UUID id, UUID tenantId, String email, String tokenHash, UUID invitedBy,
                                String status, Instant expiresAt) {}

    public record InvitationListRow(UUID id, String email, String invitedBy, Instant createdAt, Instant expiresAt) {}

    public record ResetRow(UUID id, UUID userId) {}

    private static final String INVITATION_COLS = "id, tenant_id, email, token_hash, invited_by, status, expires_at";

    private static final RowMapper<InvitationRow> INVITATION = (rs, i) -> new InvitationRow(
            rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getString("email"),
            rs.getString("token_hash"), rs.getObject("invited_by", UUID.class), rs.getString("status"),
            instant(rs, "expires_at"));

    private static final RowMapper<InvitationListRow> INVITATION_LIST = (rs, i) -> new InvitationListRow(
            rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("invited_by"),
            instant(rs, "created_at"), instant(rs, "expires_at"));

    private final JdbcTemplate jdbc;

    public AccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    // ---------------- invitations ----------------

    /** First step of the public accept flow: lets this transaction see the one invitation whose token hash matches. */
    public void useInviteToken(String tokenHash) {
        jdbc.queryForObject("select set_config('app.invite_token_hash', ?, true)", String.class, tokenHash);
    }

    public Optional<InvitationRow> findInvitationByTokenHash(String tokenHash) {
        return jdbc.query("select " + INVITATION_COLS + " from identity.invitations where token_hash = ?",
                INVITATION, tokenHash).stream().findFirst();
    }

    public Optional<InvitationRow> findInvitation(UUID tenantId, UUID id) {
        return jdbc.query("select " + INVITATION_COLS + " from identity.invitations where tenant_id = ? and id = ?",
                INVITATION, tenantId, id).stream().findFirst();
    }

    public Optional<InvitationRow> lockInvitation(UUID tenantId, UUID id) {
        return jdbc.query("select " + INVITATION_COLS
                        + " from identity.invitations where tenant_id = ? and id = ? for update",
                INVITATION, tenantId, id).stream().findFirst();
    }

    public void revokeExpiredPending(UUID tenantId, String email) {
        jdbc.update("update identity.invitations set status = 'REVOKED', updated_at = now() "
                        + "where tenant_id = ? and lower(email) = lower(?) and status = 'PENDING' and expires_at < now()",
                tenantId, email);
    }

    public boolean hasPendingInvitation(UUID tenantId, String email) {
        Boolean exists = jdbc.queryForObject("select exists (select 1 from identity.invitations "
                        + "where tenant_id = ? and lower(email) = lower(?) and status = 'PENDING')",
                Boolean.class, tenantId, email);
        return Boolean.TRUE.equals(exists);
    }

    public UUID insertInvitation(UUID tenantId, String email, String tokenHash, UUID invitedBy, Instant expiresAt) {
        return jdbc.queryForObject("insert into identity.invitations (tenant_id, email, token_hash, invited_by, expires_at) "
                + "values (?, ?, ?, ?, ?) returning id", UUID.class, tenantId, email, tokenHash, invitedBy, utc(expiresAt));
    }

    public void replaceInvitationRoles(UUID tenantId, UUID invitationId, Collection<UUID> roleIds) {
        jdbc.update("delete from identity.invitation_roles where tenant_id = ? and invitation_id = ?",
                tenantId, invitationId);
        jdbc.batchUpdate("insert into identity.invitation_roles (tenant_id, invitation_id, role_id) values (?, ?, ?)",
                roleIds, 100, (ps, roleId) -> {
                    ps.setObject(1, tenantId);
                    ps.setObject(2, invitationId);
                    ps.setObject(3, roleId);
                });
    }

    public List<UUID> invitationRoleIds(UUID tenantId, UUID invitationId) {
        return jdbc.query("select role_id from identity.invitation_roles where tenant_id = ? and invitation_id = ?",
                (rs, i) -> rs.getObject("role_id", UUID.class), tenantId, invitationId);
    }

    public Map<UUID, List<RoleRef>> invitationRoles(UUID tenantId) {
        Map<UUID, List<RoleRef>> out = new HashMap<>();
        jdbc.query("""
                        select ir.invitation_id, r.id, r.name
                        from identity.invitation_roles ir
                        join identity.roles r on r.id = ir.role_id and r.tenant_id = ir.tenant_id
                        where ir.tenant_id = ? order by r.name
                        """,
                (RowCallbackHandler) rs -> out
                        .computeIfAbsent(rs.getObject("invitation_id", UUID.class), k -> new ArrayList<>())
                        .add(new RoleRef(rs.getObject("id", UUID.class), rs.getString("name"))),
                tenantId);
        return out;
    }

    private static final String PENDING_LIST = """
            select i.id, i.email, u.display_name as invited_by, i.created_at, i.expires_at
            from identity.invitations i
            join identity.users u on u.id = i.invited_by
            where i.tenant_id = ? and i.status = 'PENDING'
            """;

    public List<InvitationListRow> listPendingInvitations(UUID tenantId) {
        return jdbc.query(PENDING_LIST + " order by i.created_at desc", INVITATION_LIST, tenantId);
    }

    public Optional<InvitationListRow> findPendingInvitation(UUID tenantId, UUID id) {
        return jdbc.query(PENDING_LIST + " and i.id = ?", INVITATION_LIST, tenantId, id).stream().findFirst();
    }

    public void rotateInvitationToken(UUID tenantId, UUID id, String tokenHash, Instant expiresAt) {
        jdbc.update("update identity.invitations set token_hash = ?, expires_at = ?, updated_at = now(), "
                + "version = version + 1 where tenant_id = ? and id = ?", tokenHash, utc(expiresAt), tenantId, id);
    }

    public void revokeInvitation(UUID tenantId, UUID id) {
        jdbc.update("update identity.invitations set status = 'REVOKED', updated_at = now(), version = version + 1 "
                + "where tenant_id = ? and id = ?", tenantId, id);
    }

    public void markInvitationAccepted(UUID tenantId, UUID id, UUID userId) {
        jdbc.update("update identity.invitations set status = 'ACCEPTED', accepted_at = now(), accepted_user_id = ?, "
                + "updated_at = now(), version = version + 1 where tenant_id = ? and id = ?", userId, tenantId, id);
    }

    // ---------------- users & lookups ----------------

    public boolean userExists(String email) {
        Boolean exists = jdbc.queryForObject(
                "select exists (select 1 from identity.users where lower(email) = lower(?))", Boolean.class, email);
        return Boolean.TRUE.equals(exists);
    }

    public UUID insertUser(String email, String displayName, String passwordHash) {
        return jdbc.queryForObject("insert into identity.users (email, display_name, password_hash, email_verified_at) "
                + "values (?, ?, ?, now()) returning id", UUID.class, email, displayName, passwordHash);
    }

    public String tenantName(UUID tenantId) {
        return jdbc.queryForObject("select name from platform.tenants where id = ?", String.class, tenantId);
    }

    public String userDisplayName(UUID userId) {
        return jdbc.queryForObject("select display_name from identity.users where id = ?", String.class, userId);
    }

    public void updatePassword(UUID userId, String passwordHash) {
        jdbc.update("update identity.users set password_hash = ?, failed_login_count = 0, locked_until = null, "
                + "updated_at = now(), version = version + 1 where id = ?", passwordHash, userId);
    }

    /** Signs the user out everywhere: every session and every refresh token. */
    public void revokeAllSessions(UUID userId) {
        jdbc.update("update identity.sessions set revoked_at = now() where user_id = ? and revoked_at is null", userId);
        jdbc.update("update identity.refresh_tokens set revoked_at = now() where revoked_at is null "
                + "and session_id in (select id from identity.sessions where user_id = ?)", userId);
    }

    // ---------------- password reset ----------------

    public int countRecentResetTokens(UUID userId, Instant since) {
        Integer n = jdbc.queryForObject("select count(*) from identity.password_reset_tokens "
                + "where user_id = ? and created_at > ?", Integer.class, userId, utc(since));
        return n == null ? 0 : n;
    }

    /** Marks every unused token of the user as used, so older links stop working. */
    public void invalidateResetTokens(UUID userId) {
        jdbc.update("update identity.password_reset_tokens set used_at = now() where user_id = ? and used_at is null",
                userId);
    }

    public void insertResetToken(UUID userId, String tokenHash, Instant expiresAt) {
        jdbc.update("insert into identity.password_reset_tokens (user_id, token_hash, expires_at) values (?, ?, ?)",
                userId, tokenHash, utc(expiresAt));
    }

    public Optional<ResetRow> lockValidResetToken(String tokenHash) {
        return jdbc.query("select id, user_id from identity.password_reset_tokens "
                        + "where token_hash = ? and used_at is null and expires_at > now() for update",
                (rs, i) -> new ResetRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class)),
                tokenHash).stream().findFirst();
    }
}