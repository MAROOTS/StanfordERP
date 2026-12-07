package com.stanford.erp.identity;

import com.stanford.erp.identity.AccountRepository.ResetRow;
import com.stanford.erp.identity.AuthDtos.ClientInfo;
import com.stanford.erp.identity.IdentityRepository.UserRecord;
import com.stanford.erp.platform.config.AppProperties;
import com.stanford.erp.platform.mail.EmailTemplates;
import com.stanford.erp.platform.mail.MailOutbox;
import com.stanford.erp.platform.web.BusinessRuleException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PasswordResetService {

    private static final int MAX_REQUESTS_PER_HOUR = 5;

    private final IdentityRepository identity;
    private final AccountRepository accounts;
    private final TokenService tokens;
    private final PasswordEncoder encoder;
    private final MailOutbox mail;
    private final AppProperties props;

    public PasswordResetService(IdentityRepository identity, AccountRepository accounts, TokenService tokens,
                                PasswordEncoder encoder, MailOutbox mail, AppProperties props) {
        this.identity = identity;
        this.accounts = accounts;
        this.tokens = tokens;
        this.encoder = encoder;
        this.mail = mail;
        this.props = props;
    }

    /** Always returns normally: the caller must not learn whether the email has an account. */
    @Transactional
    public void request(String email) {
        Optional<UserRecord> found = identity.findUserByEmail(email.trim());
        if (found.isEmpty() || !"ACTIVE".equals(found.get().status())) {
            return;
        }
        UserRecord user = found.get();
        if (accounts.countRecentResetTokens(user.id(), Instant.now().minus(Duration.ofHours(1)))
                >= MAX_REQUESTS_PER_HOUR) {
            return;
        }
        accounts.invalidateResetTokens(user.id());   // only the newest link works
        String token = tokens.newOpaqueToken();
        Duration ttl = props.passwordReset().ttl();
        accounts.insertResetToken(user.id(), TokenService.hash(token), Instant.now().plus(ttl));
        mail.queue(EmailTemplates.passwordReset(user.email(), user.displayName(),
                props.publicUrl() + "/reset-password#token=" + token, ttl));
    }

    @Transactional
    public void confirm(String token, String newPassword, ClientInfo client) {
        ResetRow row = accounts.lockValidResetToken(TokenService.hash(token))
                .orElseThrow(PasswordResetService::invalidLink);
        UserRecord user = identity.findUserById(row.userId())
                .filter(u -> "ACTIVE".equals(u.status()))
                .orElseThrow(PasswordResetService::invalidLink);

        // A weak password throws and rolls back, so the link stays valid for another try.
        PasswordPolicy.check(newPassword, user.email(), user.displayName());

        accounts.updatePassword(user.id(), encoder.encode(newPassword));
        accounts.invalidateResetTokens(user.id());
        accounts.revokeAllSessions(user.id());
        identity.insertLoginEvent(user.id(), user.email(), "PASSWORD_RESET", true, client.ip(), client.userAgent());
    }

    private static BusinessRuleException invalidLink() {
        return new BusinessRuleException(HttpStatus.BAD_REQUEST, "invalid_link");
    }
}