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
    private static final String DIRECTORY_COLUMNS = "SELECT id, email, role, status, created_at, email_verified_at FROM users";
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

                WHERE (:status IS NULL OR status = :status)
                  AND (:beforeId IS NULL OR id < :beforeId)
                  AND ((:id IS NOT NULL AND id = :id)
                       OR (:id IS NULL AND strpos(lower(email), lower(:term)) > 0))
                ORDER BY id DESC LIMIT :limit
                """).param("status", status == null ? null : status.name(), Types.VARCHAR)
                .param("beforeId", beforeId, Types.BIGINT).param("id", id, Types.BIGINT)
                .param("term", term).param("limit", PAGE_SIZE + 1)).list();
        if (rows.size() <= PAGE_SIZE) return new Page(rows, null);
        return new Page(rows.subList(0, PAGE_SIZE), rows.get(PAGE_SIZE - 1).id());
    }

    Entry get(long id) {
        return directory(jdbc.sql(DIRECTORY_COLUMNS + " WHERE id = :id").param("id", id)).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This account could not be found."));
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
                row.getString("role"), row.getString("status"), row.getObject("created_at", OffsetDateTime.class),
                row.getObject("email_verified_at", OffsetDateTime.class)));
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

    record Entry(long id, String email, String role, String status, OffsetDateTime createdAt,
                 OffsetDateTime emailVerifiedAt) {}
    record Page(List<Entry> items, Long nextBeforeId) {}
}
