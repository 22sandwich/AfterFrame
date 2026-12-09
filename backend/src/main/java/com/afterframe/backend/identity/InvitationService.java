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
                SELECT i.id, i.created_at, i.expires_at, i.revoked_at, i.used_at,
                    CASE
                        WHEN i.used_at IS NOT NULL THEN 'REDEEMED'
                        WHEN i.revoked_at IS NOT NULL THEN 'REVOKED'
                        WHEN i.expires_at <= statement_timestamp() THEN 'EXPIRED'
                        ELSE 'ACTIVE'
                    END AS status,
                    i.created_by,
                    u.display_name AS creator_display_name,
                    u.email AS creator_email,
                    u.role AS creator_role
                FROM invitations i
                JOIN users u ON u.id = i.created_by
                WHERE :beforeId IS NULL OR i.id < :beforeId
                ORDER BY i.id DESC LIMIT :limit
                """)
                .param("beforeId", beforeId, Types.BIGINT)
                .param("limit", PAGE_SIZE + 1)
                .query((row, index) -> new InvitationStatus(row.getLong("id"),
                        row.getObject("created_at", OffsetDateTime.class),
                        row.getObject("expires_at", OffsetDateTime.class),
                        row.getObject("revoked_at", OffsetDateTime.class),
                        row.getObject("used_at", OffsetDateTime.class),
                        row.getString("status"),
                        row.getLong("created_by"),
                        row.getString("creator_display_name"),
                        row.getString("creator_email"),
                        row.getString("creator_role"))).list();
        if (results.size() <= PAGE_SIZE) {
            return new InvitationPage(results, null);
        }
        var page = results.subList(0, PAGE_SIZE);
        return new InvitationPage(page, page.getLast().id());
    }

    @Transactional(readOnly = true)
    MemberInvitationOverview listForMember(long memberId) {
        var user = jdbc.sql("""
                SELECT role, can_issue_invitations, invitation_limit
                FROM users
                WHERE id = :id AND status = 'ACTIVE'
                """)
                .param("id", memberId)
                .query((row, index) -> new MemberIssuer(
                        "ADMIN".equals(row.getString("role")),
                        row.getBoolean("can_issue_invitations"),
                        row.getInt("invitation_limit")))
                .optional()
                .orElseThrow(InvitationAdministrationDeniedException::new);
        boolean canIssue = user.admin() || user.canIssue();
        int effectiveLimit = user.admin() ? 0 : user.limit();
        int usedQuota = jdbc.sql("""
                SELECT count(*) FROM invitations
                WHERE created_by = :id AND revoked_at IS NULL
                """)
                .param("id", memberId)
                .query(Integer.class).single();
        var items = jdbc.sql("""
                SELECT id, created_at, expires_at, revoked_at, used_at,
                    CASE
                        WHEN used_at IS NOT NULL THEN 'REDEEMED'
                        WHEN revoked_at IS NOT NULL THEN 'REVOKED'
                        WHEN expires_at <= statement_timestamp() THEN 'EXPIRED'
                        ELSE 'ACTIVE'
                    END AS status
                FROM invitations
                WHERE created_by = :id
                ORDER BY id DESC
                LIMIT 50
                """)
                .param("id", memberId)
                .query((row, index) -> new MemberInvitationItem(row.getLong("id"),
                        row.getObject("created_at", OffsetDateTime.class),
                        row.getObject("expires_at", OffsetDateTime.class),
                        row.getObject("revoked_at", OffsetDateTime.class),
                        row.getObject("used_at", OffsetDateTime.class),
                        row.getString("status")))
                .list();
        return new MemberInvitationOverview(canIssue, effectiveLimit, usedQuota, items);
    }

    @Transactional
    IssuedInvitation issueAsMember(long memberId, Instant expiresAt) {
        var user = jdbc.sql("""
                SELECT role, can_issue_invitations, invitation_limit
                FROM users
                WHERE id = :id AND status = 'ACTIVE' AND (can_issue_invitations = true OR role = 'ADMIN')
                FOR UPDATE
                """)
                .param("id", memberId)
                .query((row, index) -> new MemberIssuer(
                        "ADMIN".equals(row.getString("role")),
                        row.getBoolean("can_issue_invitations"),
                        row.getInt("invitation_limit")))
                .optional()
                .orElseThrow(InvitationAdministrationDeniedException::new);
        if (!user.admin() && user.limit() > 0) {
            int usedQuota = jdbc.sql("""
                    SELECT count(*) FROM invitations
                    WHERE created_by = :id AND revoked_at IS NULL
                    """)
                    .param("id", memberId)
                    .query(Integer.class).single();
            if (usedQuota >= user.limit()) {
                throw new InvitationQuotaExceededException();
            }
        }
        String code = IdentityToken.generate();
        long id = jdbc.sql("""
                INSERT INTO invitations (created_by, code_hash, created_at, expires_at)
                SELECT :issuer, :digest, statement_timestamp(), :expiresAt
                WHERE :expiresAt > statement_timestamp()
                RETURNING id
                """)
                .param("issuer", memberId)
                .param("digest", IdentityToken.digest(code))
                .param("expiresAt", utc(expiresAt))
                .query(Long.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("Invitation expiry must be in the future."));
        return new IssuedInvitation(id, code, expiresAt);
    }

    @Transactional
    boolean revokeOwn(long memberId, long invitationId) {
        return jdbc.sql("""
                UPDATE invitations SET revoked_at = statement_timestamp()
                WHERE id = :id AND created_by = :memberId AND used_at IS NULL AND revoked_at IS NULL
                  AND expires_at > statement_timestamp()
                """)
                .param("id", invitationId)
                .param("memberId", memberId)
                .update() == 1;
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

    private record MemberIssuer(boolean admin, boolean canIssue, int limit) {}

    record InvitationStatus(long id, OffsetDateTime createdAt, OffsetDateTime expiresAt,
                            OffsetDateTime revokedAt, OffsetDateTime usedAt, String status,
                            long creatorId, String creatorDisplayName, String creatorEmail, String creatorRole) {}

    record MemberInvitationItem(long id, OffsetDateTime createdAt, OffsetDateTime expiresAt,
                                OffsetDateTime revokedAt, OffsetDateTime usedAt, String status) {}

    record MemberInvitationOverview(boolean canIssue, int invitationLimit, int usedQuota,
                                    List<MemberInvitationItem> items) {}

    record InvitationPage(List<InvitationStatus> items, Long nextBeforeId) {}

    static final class InvitationQuotaExceededException extends RuntimeException {
        InvitationQuotaExceededException() {
            super("You have reached your invitation code limit.");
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
