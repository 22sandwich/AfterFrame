package com.afterframe.backend.catalog;

import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.json.JsonMapper;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
public class CatalogImports {
    private static final int MAX_QIDS = 500;
    private static final long WORKER_LOCK = 7213001;
    private static final long QUEUE_LOCK = 7213002;
    private final JdbcClient jdbc;
    private final WikidataCatalogWriter writer;
    private final TransactionTemplate transactions;
    private final TransactionTemplate itemWrites;
    private final JsonMapper json;
    private final boolean enabled;

    CatalogImports(JdbcTemplate jdbc, TransactionTemplate transactions, JsonMapper json,
            @Value("${afterframe.catalog.import.enabled:false}") boolean enabled) {
        this.jdbc = JdbcClient.create(jdbc);
        this.writer = new WikidataCatalogWriter(jdbc);
        this.transactions = transactions;
        this.itemWrites = new TransactionTemplate(transactions.getTransactionManager());
        this.itemWrites.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        this.json = json;
        this.enabled = enabled;
    }

    public Page jobs(Long beforeId) {
        if (beforeId != null && beforeId < 1) throw badRequest("Enter a positive job ID.");
        var jobs = jdbc.sql("""
                SELECT id, state, created_at, retry_at FROM catalog_import_jobs
                WHERE CAST(:before AS bigint) IS NULL OR id < :before ORDER BY id DESC LIMIT 26
                """).param("before", beforeId).query(CatalogImports::jobRow).list();
        if (jobs.size() <= 25) return new Page(enabled, jobs, null);
        return new Page(enabled, jobs.subList(0, 25), jobs.get(24).id());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Details details(long id) {
        var job = jdbc.sql("SELECT id, state, created_at, retry_at FROM catalog_import_jobs WHERE id = :id")
                .param("id", id).query(CatalogImports::jobRow).optional().orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Import job not found."));
        var items = jdbc.sql("""
                SELECT qid, state, occurrences, title, existing_film, reason FROM catalog_import_items
                WHERE job_id = :id ORDER BY length(qid), qid
                """).param("id", id).query(Item.class).list();
        return new Details(enabled, job, items);
    }

    @Transactional
    public long create(long actor, List<String> input) {
        requireEnabled();
        if (input == null || input.isEmpty() || input.size() > MAX_QIDS
                || input.stream().anyMatch(qid -> qid == null || !WikidataFilm.QID.matcher(qid.strip()).matches())) {
            throw badRequest("Enter 1 to 500 Wikidata film QIDs, such as Q25188.");
        }
        jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", QUEUE_LOCK).query((row, index) -> 1).single();
        int active = jdbc.sql("""
                SELECT count(*) FROM catalog_import_jobs WHERE state IN ('PREVIEWING', 'PAUSED', 'APPLYING')
                """).query(Integer.class).single();
        if (active >= 5) throw conflict("The import queue is full. Check the active jobs first.");
        long id = jdbc.sql("""
                INSERT INTO catalog_import_jobs (created_by, state) VALUES (:actor, 'PREVIEWING') RETURNING id
                """).param("actor", actor).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO catalog_import_items (job_id, qid, state, occurrences)
                SELECT :id, qid, 'PENDING', count(*) FROM unnest(string_to_array(:qids, ',')) AS qid GROUP BY qid
                """).param("id", id)
                .param("qids", String.join(",", input.stream().map(String::strip).toList())).update();
        return id;
    }

    @Transactional
    public void resume(long id) {
        requireEnabled();
        int changed = jdbc.sql("""
                UPDATE catalog_import_jobs SET state = 'PREVIEWING', retry_at = NULL
                WHERE id = :id AND state = 'PAUSED' AND retry_at <= clock_timestamp()
                """).param("id", id).update();
        if (changed != 1) throw conflict("The preview cannot be resumed yet. Check the job status.");
    }

    @Transactional
    public void queueApply(long id) {
        requireEnabled();
        int changed = jdbc.sql("""
                UPDATE catalog_import_jobs SET state = 'APPLYING' WHERE id = :id AND state = 'READY'
                AND EXISTS (SELECT 1 FROM catalog_import_items WHERE job_id = :id AND state = 'READY')
                """).param("id", id).update();
        if (changed != 1) throw conflict("The job has no completed preview ready to apply.");
    }

    void advance(PreviewSource source) {
        transactions.executeWithoutResult(status -> {
            boolean locked = jdbc.sql("SELECT pg_try_advisory_xact_lock(:key)")
                    .param("key", WORKER_LOCK).query(Boolean.class).single();
            if (!locked) return;
            var work = jdbc.sql("""
                    SELECT job.id, job.state, item.qid, CAST(item.snapshot AS text) AS snapshot
                    FROM catalog_import_jobs job JOIN catalog_import_items item ON item.job_id = job.id
                    WHERE (job.state = 'APPLYING' AND item.state = 'READY')
                       OR (job.state = 'PREVIEWING' AND item.state = 'PENDING' AND NOT EXISTS (
                            SELECT 1 FROM catalog_import_jobs WHERE state = 'PAUSED' AND retry_at > clock_timestamp()))
                    ORDER BY (job.state = 'APPLYING') DESC, job.id, item.qid LIMIT 1
                    """).query(Work.class).optional();
            work.ifPresent(item -> {
                if (item.state().equals("PREVIEWING")) preview(source, item);
                else apply(item);
            });
        });
    }

    private void preview(PreviewSource source, Work item) {
        try {
            var preview = source.fetch(item.qid());
            jdbc.sql("""
                    UPDATE catalog_import_items SET state = 'READY', title = :title,
                        existing_film = EXISTS (SELECT 1 FROM movies WHERE wikidata_qid = :qid),
                        snapshot = CAST(:snapshot AS jsonb)
                    WHERE job_id = :id AND qid = :qid
                    """).param("id", item.id()).param("qid", item.qid()).param("title", preview.film().title())
                    .param("snapshot", json.writeValueAsString(preview)).update();
        } catch (WikidataClient.MissingEntity | IllegalArgumentException invalid) {
            finishItem(item, "INVALID", invalid.getMessage());
        } catch (IOException failure) {
            long delay = failure instanceof WikidataClient.TemporarilyUnavailable unavailable
                    ? unavailable.retryAfterSeconds : 60;
            jdbc.sql("""
                    UPDATE catalog_import_jobs SET state = 'PAUSED',
                        retry_at = clock_timestamp() + (:seconds * interval '1 second')
                    WHERE id = :id
                    """).param("seconds", delay).param("id", item.id()).update();
            return;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return;
        }
        finishJob(item.id(), "PENDING", "READY");
    }

    private void apply(Work item) {
        try {
            var preview = json.readValue(item.snapshot(), WikidataPreview.class);
            boolean saved = Boolean.TRUE.equals(itemWrites.execute(status -> {
                var directorIds = new HashMap<String, Long>();
                for (var director : preview.directors()) {
                    directorIds.put(director.qid(), writer.saveDirector(director.qid(), director.name(), director.retrievedAt()));
                }
                boolean updated = writer.saveMovie(preview.film(), directorIds, preview.retrievedAt());
                if (!updated) status.setRollbackOnly();
                return updated;
            }));
            finishItem(item, saved ? "APPLIED" : "SUPERSEDED", saved ? null : "A newer Wikidata import already exists.");
        } catch (DataIntegrityViolationException | IllegalStateException conflict) {
            finishItem(item, "FAILED", "The film conflicts with existing catalog data.");
        }
        finishJob(item.id(), "READY", "FINISHED");
    }

    private void finishItem(Work item, String state, String reason) {
        jdbc.sql("""
                UPDATE catalog_import_items SET state = :state, snapshot = NULL, reason = :reason
                WHERE job_id = :id AND qid = :qid
                """).param("state", state).param("reason", reason).param("id", item.id()).param("qid", item.qid()).update();
    }

    private void finishJob(long id, String pending, String done) {
        jdbc.sql("""
                UPDATE catalog_import_jobs SET state = :done WHERE id = :id AND NOT EXISTS (
                    SELECT 1 FROM catalog_import_items WHERE job_id = :id AND state = :pending)
                """).param("done", done).param("id", id).param("pending", pending).update();
    }

    private void requireEnabled() {
        if (!enabled) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Wikidata import is disabled.");
    }

    private static Job jobRow(ResultSet row, int index) throws SQLException {
        return new Job(row.getLong("id"), row.getString("state"), row.getObject("created_at", OffsetDateTime.class),
                row.getObject("retry_at", OffsetDateTime.class));
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    interface PreviewSource {
        WikidataPreview fetch(String qid) throws IOException, InterruptedException;
    }

    private record Work(long id, String state, String qid, String snapshot) {}
    public record Job(long id, String state, OffsetDateTime createdAt, OffsetDateTime retryAt) {}
    public record Item(String qid, String state, int occurrences, String title, Boolean existingFilm, String reason) {}
    public record Page(boolean enabled, List<Job> jobs, Long nextBeforeId) {}
    public record Details(boolean enabled, Job job, List<Item> items) {}
}
