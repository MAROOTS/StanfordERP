package com.stanford.erp.identity;

import com.stanford.erp.identity.AuthDtos.ClientInfo;
import com.stanford.erp.identity.AuthDtos.MeResponse;
import com.stanford.erp.identity.AuthDtos.TokenResponse;
import com.stanford.erp.identity.IdentityRepository.RefreshRecord;
import com.stanford.erp.identity.IdentityRepository.UserRecord;
import com.stanford.erp.platform.security.JwtProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Failure paths RETURN empty instead of throwing, so the failure bookkeeping
 * (attempt counters, revocations, events) commits instead of rolling back.
 */
@Service
public class AuthService {

    private static final int MAX_FAILED_LOGINS = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);

    private final IdentityRepository repo;
    private final TokenService tokens;
    private final PasswordEncoder encoder;
    private final JwtProperties props;
    private final String dummyHash;

    public AuthService(IdentityRepository repo, TokenService tokens, PasswordEncoder encoder, JwtProperties props) {
        this.repo = repo;
        this.tokens = tokens;
        this.encoder = encoder;
        this.props = props;
        this.dummyHash = encoder.encode("timing-equalisation-only");
    }

    @Transactional
    public Optional<TokenResponse> login(String email, String password, ClientInfo client) {
        String normalized = email.trim();
        Optional<UserRecord> found = repo.findUserByEmail(normalized);

        if (found.isEmpty()) {
            encoder.matches(password, dummyHash); // same work as a real user, so timing does not reveal existence
            repo.insertLoginEvent(null, normalized, "LOGIN", false, client.ip(), client.userAgent());
            return Optional.empty();
        }

        UserRecord user = found.get();
        Instant now = Instant.now();
        boolean locked = user.lockedUntil() != null && user.lockedUntil().isAfter(now);
        boolean active = "ACTIVE".equals(user.status());
        String hash = user.passwordHash() != null ? user.passwordHash() : dummyHash;
        boolean passwordOk = encoder.matches(password, hash) && user.passwordHash() != null;

        if (locked || !active || !passwordOk) {
            if (active && !locked) {
                repo.recordFailure(user.id(), MAX_FAILED_LOGINS, LOCK_DURATION.toSeconds());
            }
            repo.insertLoginEvent(user.id(), normalized, "LOGIN", false, client.ip(), client.userAgent());
            return Optional.empty();
        }

        repo.recordSuccess(user.id());
        UUID sessionId = repo.createSession(user.id(), now.plus(props.sessionMaxAge()),
                client.userAgent(), client.ip());
        TokenResponse response = issuePair(user.id(), sessionId, now.plus(props.refreshTtl()));
        repo.insertLoginEvent(user.id(), normalized, "LOGIN", true, client.ip(), client.userAgent());
        return Optional.of(response);
    }

    @Transactional
    public Optional<TokenResponse> refresh(String presentedToken, ClientInfo client) {
        Optional<RefreshRecord> found = repo.findRefreshToken(TokenService.hash(presentedToken));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        RefreshRecord rt = found.get();
        Instant now = Instant.now();

        boolean dead = rt.revokedAt() != null
                || rt.sessionRevokedAt() != null
                || rt.expiresAt().isBefore(now)
                || rt.sessionExpiresAt().isBefore(now);
        if (dead) {
            return Optional.empty();
        }

        // Atomic claim. If someone already used this token, it was replayed: kill the whole session.
        if (!repo.markRefreshUsed(rt.id())) {
            repo.revokeSession(rt.sessionId());
            repo.insertLoginEvent(rt.userId(), null, "REFRESH_REUSE", false, client.ip(), client.userAgent());
            return Optional.empty();
        }

        Optional<UserRecord> user = repo.findUserById(rt.userId());
        if (user.isEmpty() || !"ACTIVE".equals(user.get().status())) {
            repo.revokeSession(rt.sessionId());
            return Optional.empty();
        }

        Instant nextExpiry = now.plus(props.refreshTtl());
        if (nextExpiry.isAfter(rt.sessionExpiresAt())) {
            nextExpiry = rt.sessionExpiresAt(); // session has an absolute maximum lifetime
        }
        String newRefresh = tokens.newRefreshToken();
        UUID newTokenId = repo.insertRefreshToken(rt.sessionId(), TokenService.hash(newRefresh), nextExpiry);
        repo.setReplacedBy(rt.id(), newTokenId);
        repo.touchSession(rt.sessionId());
        repo.insertLoginEvent(rt.userId(), null, "REFRESH", true, client.ip(), client.userAgent());

        return Optional.of(new TokenResponse(
                tokens.issueAccessToken(rt.userId(), rt.sessionId()),
                newRefresh, "Bearer", props.accessTtl().toSeconds()));
    }

    @Transactional
    public void logout(String presentedToken, ClientInfo client) {
        repo.findRefreshToken(TokenService.hash(presentedToken)).ifPresent(rt -> {
            repo.revokeSession(rt.sessionId());
            repo.insertLoginEvent(rt.userId(), null, "LOGOUT", true, client.ip(), client.userAgent());
        });
    }

    @Transactional(readOnly = true)
    public Optional<MeResponse> me(UUID userId) {
        return repo.findUserById(userId).map(u ->
                new MeResponse(u.id(), u.email(), u.displayName(), repo.findActiveMemberships(u.id())));
    }

    private TokenResponse issuePair(UUID userId, UUID sessionId, Instant refreshExpiry) {
        String refresh = tokens.newRefreshToken();
        repo.insertRefreshToken(sessionId, TokenService.hash(refresh), refreshExpiry);
        return new TokenResponse(tokens.issueAccessToken(userId, sessionId), refresh, "Bearer",
                props.accessTtl().toSeconds());
    }
}