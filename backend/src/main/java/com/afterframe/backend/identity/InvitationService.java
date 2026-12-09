package com.afterframe.backend.identity;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.sql.Types;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("local-db & !wikidata-import")
class InvitationService {
    private static final int PAGE_SIZE = 25;
    private final JdbcClient jdbc;

    InvitationService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    InvitationPage list(long administratorId, Long beforeId) {
        requireActiveAdministrator(administratorId);
        var results = jdbc.sql("""
                SELECT id, created_at, expires_at, revoked_at, used_at,
                    CASE
                        WHEN used_at IS NOT NULL THEN 'REDEEMED'
                        WHEN revoked_at IS NOT NULL THEN 'REVOKED'
                        WHEN expires_at <= statement_timestamp() THEN 'EXPIRED'
                        ELSE 'ACTIVE'
                    END AS status
                FROM invitations
                WHERE :beforeId IS NULL OR id < :beforeId
                ORDER BY id DESC LIMIT :limit
                """)
                .param("beforeId", beforeId, Types.BIGINT)
                .param("limit", PAGE_SIZE + 1)
                .query((row, index) -> new InvitationStatus(row.getLong("id"),
                        row.getObject("created_at", OffsetDateTime.class),
                        row.getObject("expires_at", OffsetDateTime.class),
                        row.getObject("revoked_at", OffsetDateTime.class),
                        row.getObject("used_at", OffsetDateTime.class), row.getString("status"))).list();
        if (results.size() <= PAGE_SIZE) {
            return new InvitationPage(results, null);
        }
        var page = results.subList(0, PAGE_SIZE);
        return new InvitationPage(page, page.getLast().id());
    }

    @Transactional
    IssuedInvitation issue(long administratorId, Instant expiresAt) {
        requireActiveAdministrator(administratorId);
        String code = IdentityToken.generate();
        long id = jdbc.sql("""
                INSERT INTO invitations (created_by, code_hash, created_at, expires_at)
                SELECT :issuer, :digest, statement_timestamp(), :expiresAt
                WHERE :expiresAt > statement_timestamp()
                RETURNING id
                """)
                .param("issuer", administratorId)
                .param("digest", IdentityToken.digest(code))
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
        return createAccount(lockActiveInvitation(code), verifiedEmail, verifiedAt, passwordHash, null);
    }

    @Transactional
    long registerVerifiedAccount(long invitationId, String verifiedEmail, Instant verifiedAt, String passwordHash) {
        return registerVerifiedAccount(invitationId, verifiedEmail, verifiedAt, passwordHash, null);
    }

    @Transactional
    long registerVerifiedAccount(long invitationId, String verifiedEmail, Instant verifiedAt, String passwordHash,
                                 String displayName) {
        lockActiveInvitation(invitationId);
        return createAccount(invitationId, verifiedEmail, verifiedAt, passwordHash, displayName);
    }

    private long createAccount(long invitationId, String verifiedEmail, Instant verifiedAt, String passwordHash,
                               String displayName) {
        if (verifiedEmail.isBlank() || passwordHash.isBlank()) {
            throw new IllegalArgumentException("Verified email and encoded password are required.");
        }
        long userId;
        try {
            userId = jdbc.sql("""
                    INSERT INTO users (email, email_verified_at, password_hash, onboarding_pending, display_name)
                    VALUES (:email, :verifiedAt, :passwordHash, true, :displayName)
                    RETURNING id
                    """)
                    .param("email", verifiedEmail.strip())
                    .param("verifiedAt", utc(verifiedAt))
                    .param("passwordHash", passwordHash)
                    .param("displayName", displayName, Types.VARCHAR)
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

    // Both lookups require a caller transaction so that the lock survives the query.
    @Transactional(propagation = Propagation.MANDATORY)
    long lockActiveInvitation(String code) {
        if (!IdentityToken.wellFormed(code)) {
            throw new InvalidInvitationException();
        }
        return jdbc.sql("""
                SELECT id FROM invitations WHERE code_hash = :digest AND used_at IS NULL
                  AND revoked_at IS NULL AND expires_at > statement_timestamp() FOR UPDATE
                """)
                .param("digest", IdentityToken.digest(code))
                .query(Long.class).optional().orElseThrow(InvalidInvitationException::new);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void lockActiveInvitation(long invitationId) {
        jdbc.sql("""
                SELECT id FROM invitations WHERE id = :id AND used_at IS NULL
                  AND revoked_at IS NULL AND expires_at > statement_timestamp() FOR UPDATE
                """)
                .param("id", invitationId)
                .query(Long.class).optional().orElseThrow(InvalidInvitationException::new);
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

    record IssuedInvitation(long id, String code, Instant expiresAt) {
        @Override
        public String toString() {
            return "IssuedInvitation[id=" + id + ", expiresAt=" + expiresAt + "]";
        }
    }

    record InvitationStatus(long id, OffsetDateTime createdAt, OffsetDateTime expiresAt,
                            OffsetDateTime revokedAt, OffsetDateTime usedAt, String status) {}

    record InvitationPage(List<InvitationStatus> items, Long nextBeforeId) {}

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
