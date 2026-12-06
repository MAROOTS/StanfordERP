package com.stanford.erp.identity;

import com.stanford.erp.identity.AuthDtos.MembershipView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class IdentityRepository {

    public record UserRecord(UUID id, String email, String displayName, String passwordHash,
                             String status, Instant lockedUntil) {}

    public record RefreshRecord(UUID id, UUID sessionId, UUID userId, Instant expiresAt, Instant revokedAt,
                                Instant sessionExpiresAt, Instant sessionRevokedAt) {}

    private final JdbcTemplate jdbc;

    public IdentityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime v = rs.getObject(col, OffsetDateTime.class);
        return v == null ? null : v.toInstant();
    }

    private static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private static UserRecord mapUser(ResultSet rs, int row) throws SQLException {
        return new UserRecord(
                rs.getObject("id", UUID.class),
                rs.getString("email"),
                rs.getString("display_name"),
                rs.getString("password_hash"),
                rs.getString("status"),
                instant(rs, "locked_until"));
    }

    private static final String USER_COLS =
            "select id, email, display_name, password_hash, status, locked_until from identity.users ";

    public Optional<UserRecord> findUserByEmail(String email) {
        return jdbc.query(USER_COLS + "where lower(email) = lower(?)", IdentityRepository::mapUser, email)
                .stream().findFirst();
    }

    public Optional<UserRecord> findUserById(UUID id) {
        return jdbc.query(USER_COLS + "where id = ?", IdentityRepository::mapUser, id)
                .stream().findFirst();
    }

    /** Counts a failure; on reaching the threshold, locks the account and resets the counter. */
    public void recordFailure(UUID userId, int threshold, long lockSeconds) {
        jdbc.update("""
                update identity.users set
                  locked_until = case when failed_login_count + 1 >= ?
                                      then now() + make_interval(secs => ?) else locked_until end,
                  failed_login_count = case when failed_login_count + 1 >= ?
                                            then 0 else failed_login_count + 1 end,
                  updated_at = now()
                where id = ?
                """, threshold, (double) lockSeconds, threshold, userId);
    }

    public void recordSuccess(UUID userId) {
        jdbc.update("""
                update identity.users set failed_login_count = 0, locked_until = null,
                  last_login_at = now(), updated_at = now() where id = ?
                """, userId);
    }

    public UUID createSession(UUID userId, Instant expiresAt, String userAgent, String ip) {
        return jdbc.queryForObject("""
                insert into identity.sessions (user_id, expires_at, user_agent, ip_address)
                values (?, ?, ?, ?) returning id
                """, UUID.class, userId, utc(expiresAt), userAgent, ip);
    }

    public UUID insertRefreshToken(UUID sessionId, String tokenHash, Instant expiresAt) {
        return jdbc.queryForObject("""
                insert into identity.refresh_tokens (session_id, token_hash, expires_at)
                values (?, ?, ?) returning id
                """, UUID.class, sessionId, tokenHash, utc(expiresAt));
    }

    public Optional<RefreshRecord> findRefreshToken(String tokenHash) {
        return jdbc.query("""
                select t.id, t.session_id, s.user_id, t.expires_at, t.revoked_at,
                       s.expires_at as session_expires_at, s.revoked_at as session_revoked_at
                from identity.refresh_tokens t
                join identity.sessions s on s.id = t.session_id
                where t.token_hash = ?
                """, (rs, i) -> new RefreshRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("session_id", UUID.class),
                rs.getObject("user_id", UUID.class),
                instant(rs, "expires_at"),
                instant(rs, "revoked_at"),
                instant(rs, "session_expires_at"),
                instant(rs, "session_revoked_at")), tokenHash).stream().findFirst();
    }

    /** Atomic claim: true only for the first caller. False means the token was already used (reuse). */
    public boolean markRefreshUsed(UUID tokenId) {
        return jdbc.update("update identity.refresh_tokens set used_at = now() where id = ? and used_at is null",
                tokenId) == 1;
    }

    public void setReplacedBy(UUID oldTokenId, UUID newTokenId) {
        jdbc.update("update identity.refresh_tokens set replaced_by = ? where id = ?", newTokenId, oldTokenId);
    }

    public void touchSession(UUID sessionId) {
        jdbc.update("update identity.sessions set last_seen_at = now() where id = ?", sessionId);
    }

    public void revokeSession(UUID sessionId) {
        jdbc.update("update identity.sessions set revoked_at = now() where id = ? and revoked_at is null", sessionId);
        jdbc.update("update identity.refresh_tokens set revoked_at = now() where session_id = ? and revoked_at is null",
                sessionId);
    }

    public void insertLoginEvent(UUID userId, String emailAttempted, String eventType, boolean success,
                                 String ip, String userAgent) {
        jdbc.update("""
                insert into identity.login_events (user_id, email_attempted, event_type, success, ip_address, user_agent)
                values (?, ?, ?, ?, ?, ?)
                """, userId, emailAttempted, eventType, success, ip, userAgent);
    }

    public List<MembershipView> findActiveMemberships(UUID userId) {
        return jdbc.query("""
                select m.id as membership_id, t.id as tenant_id, t.slug, t.name
                from identity.tenant_memberships m
                join platform.tenants t on t.id = m.tenant_id
                where m.user_id = ? and m.status = 'ACTIVE' and t.status in ('TRIAL','ACTIVE')
                order by t.name
                """, (rs, i) -> new MembershipView(
                rs.getObject("membership_id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getString("slug"),
                rs.getString("name")), userId);
    }

    public boolean isSessionActive(UUID sessionId, UUID userId) {
        Boolean ok = jdbc.queryForObject("""
                select exists (
                  select 1 from identity.sessions s
                  join identity.users u on u.id = s.user_id
                  where s.id = ? and s.user_id = ?
                    and s.revoked_at is null and s.expires_at > now()
                    and u.status = 'ACTIVE')
                """, Boolean.class, sessionId, userId);
        return Boolean.TRUE.equals(ok);
    }

    public Optional<UUID> findActiveMembershipId(UUID userId, UUID tenantId) {
        return jdbc.query("""
                select m.id
                from identity.tenant_memberships m
                join platform.tenants t on t.id = m.tenant_id
                where m.user_id = ? and m.tenant_id = ? and m.status = 'ACTIVE'
                  and t.status in ('TRIAL','ACTIVE')
                """, (rs, i) -> rs.getObject("id", UUID.class), userId, tenantId).stream().findFirst();
    }
}