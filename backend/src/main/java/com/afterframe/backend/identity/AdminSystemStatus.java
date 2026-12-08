package com.afterframe.backend.identity;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.health.contributor.CompositeHealthContributor;
import org.springframework.boot.health.contributor.HealthContributor;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.registry.HealthContributorRegistry;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AdminSystemStatus {
    private static final Duration BACKUP_FRESHNESS = Duration.ofHours(48);
    private static final Duration RESTORE_FRESHNESS = Duration.ofDays(30);
    private final HealthContributorRegistry probes;
    private final AccountMailDelivery mail;
    private final JdbcClient jdbc;
    private final AdminConfirmations confirmations;
    private final AdminAudit audit;

    AdminSystemStatus(HealthContributorRegistry probes, AccountMailDelivery mail, JdbcClient jdbc,
            AdminConfirmations confirmations, AdminAudit audit) {
        this.probes = probes;
        this.mail = mail;
        this.jdbc = jdbc;
        this.confirmations = confirmations;
        this.audit = audit;
    }

    Summary summary() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ProbeState application = probe(probes.getContributor("livenessState"));
        ProbeState database = probe(probes.getContributor("db"));
        return new Summary(now, application, database, mail.snapshot(now),
                evidence(false, now, BACKUP_FRESHNESS), evidence(true, now, RESTORE_FRESHNESS));
    }

    @Transactional
    public long record(long actor, String session, Submission report) {
        var time = report.observedAt();
        if (report.source() == null || report.succeeded() == null || time == null
                || time.isAfter(OffsetDateTime.now(ZoneOffset.UTC)) || time.getYear() < 2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a source, result, and valid evidence time.");
        }
        confirmations.consume(actor, session, AdminAction.RECORD_RECOVERY_EVIDENCE,
                report.source().isRestore ? 2 : 1, report.token());
        long id = jdbc.sql("""
                INSERT INTO system_recovery_evidence (source, observed_at, succeeded)
                VALUES (:source, :time, :succeeded)
                ON CONFLICT (source, observed_at) DO NOTHING RETURNING id
                """).param("source", report.source().name()).param("time", time).param("succeeded", report.succeeded())
                .query(Long.class).optional().orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.CONFLICT, "That evidence was already recorded."));
        audit.record(actor, AdminAction.RECORD_RECOVERY_EVIDENCE, id, AdminAudit.Result.SUCCEEDED, UUID.randomUUID());
        return id;
    }

    private Evidence evidence(boolean restore, OffsetDateTime now, Duration freshness) {
        try {
            var latest = jdbc.sql("""
                    SELECT source, observed_at, recorded_at, succeeded FROM system_recovery_evidence
                    WHERE (source = 'ISOLATED_POSTGRES_RESTORE') = :restore
                    ORDER BY observed_at DESC, id DESC LIMIT 1
                    """).param("restore", restore).query(Observation.class).optional();
            return latest.map(item -> {
                Duration age = Duration.between(item.observedAt(), now);
                EvidenceState state = age.compareTo(freshness) > 0 ? EvidenceState.STALE
                        : item.succeeded() ? EvidenceState.RECENT : EvidenceState.FAILED;
                return new Evidence(state, item.source(), item.observedAt(), item.recordedAt(), item.succeeded(),
                        Math.max(0L, age.toSeconds()), freshness.toHours());
            }).orElseGet(() -> unknown(freshness));
        } catch (DataAccessException unavailable) {
            return unknown(freshness);
        }
    }

    private static Evidence unknown(Duration freshness) {
        return new Evidence(EvidenceState.UNKNOWN, null, null, null, null, null, freshness.toHours());
    }

    private static ProbeState probe(HealthContributor contributor) {
        if (contributor instanceof HealthIndicator indicator) {
            try {
                return switch (indicator.health(false).getStatus().getCode()) {
                    case "UP" -> ProbeState.UP;
                    case "DOWN", "OUT_OF_SERVICE" -> ProbeState.DOWN;
                    default -> ProbeState.UNKNOWN;
                };
            } catch (RuntimeException unavailable) {
                return ProbeState.UNKNOWN;
            }
        }
        if (contributor instanceof CompositeHealthContributor composite) {
            boolean any = false;
            boolean uncertain = false;
            for (var child : composite) {
                ProbeState state = probe(child.contributor());
                if (state == ProbeState.DOWN) return ProbeState.DOWN;
                uncertain |= state == ProbeState.UNKNOWN;
                any = true;
            }
            if (any && !uncertain) return ProbeState.UP;
        }
        return ProbeState.UNKNOWN;
    }

    enum ProbeState { UP, DOWN, UNKNOWN }
    enum EvidenceState { RECENT, FAILED, STALE, UNKNOWN }
    enum Source {
        RAILWAY_VOLUME_BACKUP(false), POSTGRES_LOGICAL_BACKUP(false), ISOLATED_POSTGRES_RESTORE(true);

        private final boolean isRestore;

        Source(boolean isRestore) {
            this.isRestore = isRestore;
        }
    }
    private record Observation(Source source, OffsetDateTime observedAt, OffsetDateTime recordedAt, boolean succeeded) {}
    record Submission(Source source, OffsetDateTime observedAt, Boolean succeeded, String token) {}
    record Evidence(EvidenceState status, Source source, OffsetDateTime observedAt, OffsetDateTime recordedAt,
                    Boolean succeeded, Long ageSeconds, long staleAfterHours) {}
    record Summary(OffsetDateTime checkedAt, ProbeState application, ProbeState database, AccountMailDelivery.Snapshot mail,
                   Evidence backup, Evidence restore) {}
}
