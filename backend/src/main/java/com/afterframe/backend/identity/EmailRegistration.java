package com.afterframe.backend.identity;

import java.time.Duration;
import java.time.OffsetDateTime;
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
@ConditionalOnProperty(name = "afterframe.registration.enabled", havingValue = "true")
class EmailRegistration {
    private final JdbcClient jdbc;
    private final InvitationService invitations;
    private final Duration verificationLifetime;
    private final PasswordEncoder passwords;
    private final SiteSettings settings;

    EmailRegistration(JdbcClient jdbc, InvitationService invitations, PasswordEncoder passwords, SiteSettings settings,
                      @Value("${afterframe.registration.verification-lifetime:PT30M}") String verificationLifetime) {
        this.jdbc = jdbc;
        this.invitations = invitations;
        this.passwords = passwords;
        this.settings = settings;
        this.verificationLifetime = Duration.parse(verificationLifetime);
        if (this.verificationLifetime.compareTo(Duration.ofMinutes(1)) < 0
                || this.verificationLifetime.compareTo(Duration.ofHours(24)) > 0) {
            throw new IllegalArgumentException("Registration verification lifetime must be between one minute and 24 hours.");
        }
    }

    @Transactional
    Optional<String> requestVerification(String invitationCode, String email) {
        settings.requireRegistrationOpen();
        long invitationId = invitations.lockActiveInvitation(invitationCode);
        String token = IdentityToken.generate();
        int prepared = jdbc.sql("""
                INSERT INTO registration_verifications (invitation_id, email, token_hash, requested_at, expires_at)
                SELECT id, :email, :digest, statement_timestamp(),
                       LEAST(expires_at, statement_timestamp() + :seconds * INTERVAL '1 second')
                FROM invitations WHERE id = :id AND expires_at > statement_timestamp()
                ON CONFLICT (invitation_id) DO UPDATE SET email = EXCLUDED.email,
                    token_hash = EXCLUDED.token_hash, requested_at = EXCLUDED.requested_at, expires_at = EXCLUDED.expires_at
                WHERE registration_verifications.requested_at <= statement_timestamp() - INTERVAL '60 seconds'
                """)
                .param("email", email)
                .param("digest", IdentityToken.digest(token))
                .param("seconds", verificationLifetime.toSeconds())
                .param("id", invitationId)
                .update();
        return prepared == 1 ? Optional.of(token) : Optional.empty();
    }

    @Transactional
    void register(String token, String password) {
        register(token, password, null);
    }

    @Transactional
    void register(String token, String password, String displayName) {
        settings.requireRegistrationOpen();
        if (!IdentityToken.wellFormed(token)) {
            throw new InvalidVerificationException();
        }
        byte[] digest = IdentityToken.digest(token);
        long invitationId = jdbc.sql("""
                SELECT invitation_id FROM registration_verifications
                WHERE token_hash = :digest AND expires_at > statement_timestamp()
                """).param("digest", digest).query(Long.class).optional().orElseThrow(InvalidVerificationException::new);
        invitations.lockActiveInvitation(invitationId);
        boolean stillValid = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM registration_verifications
                    WHERE invitation_id = :id AND token_hash = :digest AND expires_at > statement_timestamp())
                """).param("id", invitationId).param("digest", digest).query(Boolean.class).single();
        if (!stillValid) {
            throw new InvalidVerificationException();
        }
        String passwordHash = passwords.encode(password);
        var verified = jdbc.sql("""
                DELETE FROM registration_verifications
                WHERE invitation_id = :id AND token_hash = :digest AND expires_at > statement_timestamp()
                RETURNING email, statement_timestamp() AS verified_at
                """).param("id", invitationId).param("digest", digest)
                .query((row, index) -> new VerifiedEmail(row.getString("email"),
                        row.getObject("verified_at", OffsetDateTime.class))).optional()
                .orElseThrow(InvalidVerificationException::new);
        invitations.registerVerifiedAccount(invitationId, verified.address(), verified.verifiedAt().toInstant(),
                passwordHash, displayName);
    }

    private record VerifiedEmail(String address, OffsetDateTime verifiedAt) {}

    static final class InvalidVerificationException extends RuntimeException {}
}
