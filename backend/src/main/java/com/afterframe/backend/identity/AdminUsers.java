package com.afterframe.backend.identity;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
class AdminUsers {
    private static final int PAGE_SIZE = 25;
    private static final String DIRECTORY_COLUMNS = """
            SELECT u.id, u.email, u.display_name, u.role, u.status, u.created_at, u.email_verified_at,
                   u.ai_daily_limit, u.can_issue_invitations, u.invitation_limit,
                   CASE WHEN q.usage_day = (statement_timestamp() AT TIME ZONE 'UTC')::date THEN q.request_count ELSE 0 END AS ai_requests_today
            FROM users u
            LEFT JOIN openai_request_usage q ON q.user_id = u.id
            """;
    private final JdbcClient jdbc;
    private final AdminConfirmations confirmations;
    private final AdminAudit audit;

    AdminUsers(JdbcClient jdbc, AdminConfirmations confirmations, AdminAudit audit) {
        this.jdbc = jdbc;
        this.confirmations = confirmations;
        this.audit = audit;
    }

    Page list(String query, Status status, Long beforeId) {
        String term = query == null ? "" : query.strip();
        if (term.length() > 254 || (beforeId != null && beforeId < 1)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid search and page.");
        }
        Long id = searchId(term);
        var rows = directory(jdbc.sql(DIRECTORY_COLUMNS + """

                WHERE (:status IS NULL OR u.status = :status)
                  AND (:beforeId IS NULL OR u.id < :beforeId)
                  AND ((:id IS NOT NULL AND u.id = :id)
                       OR (:id IS NULL AND (strpos(lower(u.email), lower(:term)) > 0
                                            OR strpos(lower(coalesce(u.display_name, '')), lower(:term)) > 0)))
                ORDER BY u.id DESC LIMIT :limit
                """).param("status", status == null ? null : status.name(), Types.VARCHAR)
                .param("beforeId", beforeId, Types.BIGINT).param("id", id, Types.BIGINT)
                .param("term", term).param("limit", PAGE_SIZE + 1)).list();
        if (rows.size() <= PAGE_SIZE) return new Page(rows, null);
        return new Page(rows.subList(0, PAGE_SIZE), rows.get(PAGE_SIZE - 1).id());
    }

    Entry get(long id) {
        return directory(jdbc.sql(DIRECTORY_COLUMNS + " WHERE u.id = :id").param("id", id)).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This account could not be found."));
    }

    @Transactional
    public Entry updateAiQuota(long actorId, long actorVersion, long id, Integer dailyLimit) {
        if (dailyLimit != null && (dailyLimit < 0 || dailyLimit > 10000)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Daily AI limit must be empty (site default), 0 (unlimited), or between 1 and 10,000.");
        }
        jdbc.sql("""
                SELECT id FROM users
                WHERE id = :id AND credential_version = :version AND role = 'ADMIN' AND status = 'ACTIVE'
                FOR SHARE
                """).param("id", actorId).param("version", actorVersion).query(Long.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "An active administrator is required."));
        int updated = jdbc.sql("UPDATE users SET ai_daily_limit = :limit WHERE id = :id")
                .param("limit", dailyLimit, Types.INTEGER).param("id", id).update();
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This account could not be found.");
        }
        return get(id);
    }

    @Transactional
    public Entry updateInvitePermission(long actorId, long actorVersion, long id, boolean canIssue, int invitationLimit) {
        if (invitationLimit < 0 || invitationLimit > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Invitation limit must be 0 (unlimited) or between 1 and 100.");
        }
        jdbc.sql("""
                SELECT id FROM users
                WHERE id = :id AND credential_version = :version AND role = 'ADMIN' AND status = 'ACTIVE'
                FOR SHARE
                """).param("id", actorId).param("version", actorVersion).query(Long.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "An active administrator is required."));
        int updated = jdbc.sql("""
                UPDATE users
                SET can_issue_invitations = :canIssue, invitation_limit = :limit
                WHERE id = :id
                """)
                .param("canIssue", canIssue)
                .param("limit", invitationLimit)
                .param("id", id)
                .update();
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This account could not be found.");
        }
        return get(id);
    }

    @Transactional
    public void change(long actorId, long actorVersion, String sessionId, AdminAction action, long id,
                       String token, UUID requestId) {
        jdbc.sql("""
                SELECT id FROM users
                WHERE id = :id AND credential_version = :version AND role = 'ADMIN' AND status = 'ACTIVE'
                FOR SHARE
                """).param("id", actorId).param("version", actorVersion).query(Long.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "An active administrator is required."));
        var targetVersion = jdbc.sql("""
                SELECT credential_version FROM users
                WHERE id = :id AND role = 'MEMBER' AND status = :status
                FOR UPDATE
                """).param("id", id).param("status", action.requiredMemberStatus()).query(Long.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "The member status has changed."));
        confirmations.consume(actorId, sessionId, action, id, token, targetVersion);
        boolean disabling = action == AdminAction.DISABLE_MEMBER;
        jdbc.sql("UPDATE users SET status = :status, credential_version = credential_version + 1 WHERE id = :id")
                .param("status", disabling ? "DISABLED" : "ACTIVE").param("id", id).update();
        if (disabling) {
            jdbc.sql("DELETE FROM password_resets WHERE user_id = :id").param("id", id).update();
        }
        audit.record(actorId, action, id, AdminAudit.Result.SUCCEEDED, requestId);
    }

    private static JdbcClient.MappedQuerySpec<Entry> directory(JdbcClient.StatementSpec statement) {
        return statement.query((row, index) -> new Entry(row.getLong("id"), row.getString("email"),
                row.getString("display_name"), row.getString("role"), row.getString("status"),
                row.getObject("created_at", OffsetDateTime.class),
                row.getObject("email_verified_at", OffsetDateTime.class),
                row.getObject("ai_daily_limit", Integer.class),
                row.getInt("ai_requests_today"),
                row.getBoolean("can_issue_invitations"),
                row.getInt("invitation_limit")));
    }

    private static Long searchId(String term) {
        if (!term.matches("[0-9]+")) return null;
        try {
            long id = Long.parseLong(term);
            if (id > 0) return id;
        } catch (NumberFormatException ignored) {
            // Out-of-range IDs are invalid search input.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid account ID.");
    }

    enum Status { ACTIVE, DISABLED }

    record Entry(long id, String email, String displayName, String role, String status, OffsetDateTime createdAt,
                 OffsetDateTime emailVerifiedAt, Integer aiDailyLimit, int aiRequestsToday,
                 boolean canIssueInvitations, int invitationLimit) {}
    record Page(List<Entry> items, Long nextBeforeId) {}
}
