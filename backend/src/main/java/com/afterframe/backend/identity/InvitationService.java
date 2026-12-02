package com.afterframe.backend.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("local-db & !wikidata-import")
class InvitationService {
    private static final int CODE_BYTES = 32;
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private final SecureRandom random = new SecureRandom();
    private final JdbcClient jdbc;

    InvitationService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    IssuedInvitation issue(long administratorId, Instant expiresAt) {
        requireActiveAdministrator(administratorId);
        byte[] entropy = new byte[CODE_BYTES];
        random.nextBytes(entropy);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        long id = jdbc.sql("""
                INSERT INTO invitations (created_by, code_hash, created_at, expires_at)
                SELECT :issuer, :digest, statement_timestamp(), :expiresAt
                WHERE :expiresAt > statement_timestamp()
                RETURNING id
                """)
                .param("issuer", administratorId)
                .param("digest", digest(code))
                .param("expiresAt", utc(expiresAt))
                .query(Long.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("Invitation expiry must be in the future."));
        return new IssuedInvitation(id, code, expiresAt);
    }

    @Transactional
    boolean revoke(long administratorId, long invitationId) {
        requireActiveAdministrator(administratorId);
        return jdbc.sql("""
                UPDATE invitations SET revoked_at = statement_timestamp()
                WHERE id = :id AND used_at IS NULL AND revoked_at IS NULL
                  AND expires_at > statement_timestamp()
                """)
                .param("id", invitationId)
                .update() == 1;
    }

    // Only the registration flow may call this with an already verified address and encoded password.
    @Transactional
    long registerVerifiedAccount(String code, String verifiedEmail, Instant verifiedAt, String passwordHash) {
        if (code == null || !CODE.matcher(code).matches()) {
            throw new InvalidInvitationException();
        }
        if (verifiedEmail.isBlank() || passwordHash.isBlank()) {
            throw new IllegalArgumentException("Verified email and encoded password are required.");
        }

        long invitationId = jdbc.sql("""
                SELECT id FROM invitations
                WHERE code_hash = :digest AND used_at IS NULL AND revoked_at IS NULL
                  AND expires_at > statement_timestamp()
                FOR UPDATE
                """)
                .param("digest", digest(code))
                .query(Long.class).optional().orElseThrow(InvalidInvitationException::new);

        long userId;
        try {
            userId = jdbc.sql("""
                    INSERT INTO users (email, email_verified_at, password_hash)
                    VALUES (:email, :verifiedAt, :passwordHash)
                    RETURNING id
                    """)
                    .param("email", verifiedEmail.strip())
                    .param("verifiedAt", utc(verifiedAt))
                    .param("passwordHash", passwordHash)
                    .query(Long.class).single();
        } catch (DuplicateKeyException exception) {
            throw new AccountAlreadyExistsException();
        }

        // The invitation may have expired while waiting on a lock or inserting the account.
        int redeemed = jdbc.sql("""
                UPDATE invitations SET used_at = statement_timestamp(), used_by = :userId
                WHERE id = :id AND used_at IS NULL AND revoked_at IS NULL
                  AND expires_at > statement_timestamp()
                """)
                .param("userId", userId)
                .param("id", invitationId)
                .update();
        if (redeemed != 1) {
            throw new InvalidInvitationException();
        }
        return userId;
    }

    private void requireActiveAdministrator(long userId) {
        jdbc.sql("""
                SELECT id FROM users
                WHERE id = :id AND role = 'ADMIN' AND status = 'ACTIVE'
                FOR SHARE
                """)
                .param("id", userId)
                .query(Long.class).optional().orElseThrow(InvitationAdministrationDeniedException::new);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static byte[] digest(String code) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    record IssuedInvitation(long id, String code, Instant expiresAt) {
        @Override
        public String toString() {
            return "IssuedInvitation[id=" + id + ", expiresAt=" + expiresAt + "]";
        }
    }

    static final class InvalidInvitationException extends RuntimeException {
        InvalidInvitationException() {
            super("The invitation is invalid or unavailable.");
        }
    }

    static final class AccountAlreadyExistsException extends RuntimeException {
        AccountAlreadyExistsException() {
            super("An account already exists for this address.");
        }
    }

    static final class InvitationAdministrationDeniedException extends RuntimeException {
        InvitationAdministrationDeniedException() {
            super("An active administrator is required.");
        }
    }
}
