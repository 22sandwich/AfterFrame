package com.afterframe.backend.identity;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
class AdminAudit {
    private static final int PAGE_SIZE = 25;
    private final JdbcClient jdbc;

    AdminAudit(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long actorId, AdminAction action, long targetId, Result result, UUID requestId) {
        jdbc.sql("""
                INSERT INTO admin_audit_events (actor_id, action, target_type, target_id, result, request_id)
                VALUES (:actor, :action, :type, :target, :result, :requestId)
                """).param("actor", actorId).param("action", action.name()).param("type", action.targetType)
                .param("target", targetId).param("result", result.name()).param("requestId", requestId).update();
    }

    Page list(AdminAction action, Long actorId, LocalDate from, LocalDate to, Long beforeId) {
        if ((actorId != null && actorId < 1) || (beforeId != null && beforeId < 1)
                || !validDate(from) || !validDate(to) || (from != null && to != null && from.isAfter(to))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter valid audit filters.");
        }
        var entries = jdbc.sql("""
                SELECT id, actor_id, action, target_type, target_id, result, request_id, occurred_at
                FROM admin_audit_events
                WHERE (CAST(:action AS text) IS NULL OR action = :action)
                  AND (CAST(:actor AS bigint) IS NULL OR actor_id = :actor)
                  AND (CAST(:before AS bigint) IS NULL OR id < :before)
                  AND (CAST(:fromDate AS timestamptz) IS NULL OR occurred_at >= :fromDate)
                  AND (CAST(:until AS timestamptz) IS NULL OR occurred_at < :until)
                ORDER BY id DESC LIMIT :limit
                """).param("action", action == null ? null : action.name()).param("actor", actorId)
                .param("before", beforeId).param("fromDate", utcStart(from))
                .param("until", to == null ? null : utcStart(to.plusDays(1))).param("limit", PAGE_SIZE + 1)
                .query((row, index) -> new Entry(row.getLong("id"), row.getLong("actor_id"), row.getString("action"),
                        row.getString("target_type"), row.getLong("target_id"), row.getString("result"),
                        row.getObject("request_id", UUID.class), row.getObject("occurred_at", OffsetDateTime.class)))
                .list();
        if (entries.size() <= PAGE_SIZE) return new Page(entries, null);
        return new Page(entries.subList(0, PAGE_SIZE), entries.get(PAGE_SIZE - 1).id());
    }

    private static boolean validDate(LocalDate date) {
        return date == null || (date.getYear() >= 1 && date.getYear() <= 9999);
    }

    private static OffsetDateTime utcStart(LocalDate date) {
        return date == null ? null : date.atStartOfDay().atOffset(ZoneOffset.UTC);
    }

    enum Result { SUCCEEDED, REJECTED }

    record Entry(long id, long actorId, String action, String targetType, long targetId, String result,
                 UUID requestId, OffsetDateTime occurredAt) {}
    record Page(List<Entry> items, Long nextBeforeId) {}
}
