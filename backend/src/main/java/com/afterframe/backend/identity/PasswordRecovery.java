package com.afterframe.backend.identity;

import java.time.Duration;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "afterframe.password-reset.enabled", havingValue = "true")
class PasswordRecovery {
    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    private final Duration lifetime;

    PasswordRecovery(JdbcClient jdbc, PasswordEncoder passwords,
                     @Value("${afterframe.password-reset.lifetime:PT30M}") String lifetime) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.lifetime = Duration.parse(lifetime);
        if (this.lifetime.compareTo(Duration.ofMinutes(1)) < 0 || this.lifetime.compareTo(Duration.ofHours(24)) > 0) {
            throw new IllegalArgumentException("Password reset lifetime must be between one minute and 24 hours.");
        }
    }

    @Transactional
    Optional<Delivery> requestReset(String email) {
        return jdbc.sql("""
                SELECT id, email FROM users
                WHERE lower(email) = lower(:email) AND status = 'ACTIVE' FOR UPDATE
                """).param("email", email)
                .query((row, index) -> new Account(row.getLong("id"), row.getString("email")))
                .optional().flatMap(this::issueToken);
    }

    @Transactional
    void reset(String token, String password) {
        if (!IdentityToken.wellFormed(token)) {
            throw new InvalidResetToken();
        }
        byte[] digest = IdentityToken.digest(token);
        long userId = jdbc.sql("""
                SELECT user_id FROM password_resets WHERE token_hash = :digest AND expires_at > statement_timestamp()
                """).param("digest", digest).query(Long.class).optional().orElseThrow(InvalidResetToken::new);
        jdbc.sql("""
                SELECT id FROM users WHERE id = :user AND status = 'ACTIVE' FOR UPDATE
                """).param("user", userId).query(Long.class).optional().orElseThrow(InvalidResetToken::new);
        int consumed = jdbc.sql("""
                DELETE FROM password_resets WHERE user_id = :user AND token_hash = :digest
                  AND expires_at > statement_timestamp()
                """).param("user", userId).param("digest", digest).update();
        if (consumed != 1) {
            throw new InvalidResetToken();
        }
        jdbc.sql("""
                UPDATE users SET password_hash = :hash, credential_version = credential_version + 1 WHERE id = :user
                """).param("hash", passwords.encode(password)).param("user", userId).update();
    }

    private Optional<Delivery> issueToken(Account account) {
        String token = IdentityToken.generate();
        int issued = jdbc.sql("""
                INSERT INTO password_resets (user_id, token_hash, requested_at, expires_at)
                VALUES (:user, :digest, statement_timestamp(), statement_timestamp() + :seconds * INTERVAL '1 second')
                ON CONFLICT (user_id) DO UPDATE SET token_hash = EXCLUDED.token_hash,
                    requested_at = EXCLUDED.requested_at, expires_at = EXCLUDED.expires_at
                WHERE password_resets.requested_at <= statement_timestamp() - INTERVAL '60 seconds'
                """).param("user", account.id()).param("digest", IdentityToken.digest(token))
                .param("seconds", lifetime.toSeconds()).update();
        return issued == 1 ? Optional.of(new Delivery(account.email(), token)) : Optional.empty();
    }

    private record Account(long id, String email) {}

    record Delivery(String email, String token) {
        @Override
        public String toString() {
            return "PasswordResetDelivery";
        }
    }

    static final class InvalidResetToken extends RuntimeException {}
}
