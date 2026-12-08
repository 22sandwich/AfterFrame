package com.afterframe.backend.identity;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
class AdminAssets {
    private static final Pattern QID = Pattern.compile("Q[1-9][0-9]{0,18}");
    private static final Set<String> LICENSES = Set.of("CC BY 2.0", "CC BY 3.0", "CC BY 4.0", "CC BY-SA 4.0");
    private static final String ASSET_COLUMNS = """
            id, kind, subject_qid, source_url, author, license, allowed_use, modifications, state,
            recorded_at, reviewed_at, withdrawn_at, image_key IS NOT NULL AS has_local_copy
            """;
    private final JdbcClient jdbc;
    private final AdminAudit audit;
    private final AdminConfirmations confirmations;

    AdminAssets(JdbcClient jdbc, AdminAudit audit, AdminConfirmations confirmations) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.confirmations = confirmations;
    }

    Coverage coverage() {
        return jdbc.sql("""
                WITH covered AS (
                    SELECT kind, subject_qid, bool_or(image_key IS NOT NULL) AS displayed
                    FROM catalog_assets WHERE state = 'APPROVED' AND allowed_use = 'CATALOG_DISPLAY'
                    GROUP BY kind, subject_qid
                )
                SELECT count(*) AS total_films, count(c.subject_qid) AS approved_posters,
                       0::bigint AS displayed_posters,
                       (SELECT count(*) FROM directors) AS total_directors,
                       (SELECT count(*) FROM directors d JOIN covered p ON p.subject_qid = d.wikidata_qid
                           AND p.kind = 'PORTRAIT') AS approved_portraits,
                       (SELECT count(*) FROM directors d JOIN covered p ON p.subject_qid = d.wikidata_qid
                           AND p.kind = 'PORTRAIT' AND p.displayed) AS displayed_portraits
                FROM movies m LEFT JOIN covered c ON c.subject_qid = m.wikidata_qid AND c.kind = 'POSTER'
                """).query(Coverage.class).single();
    }

    Page list(State state, Long beforeId) {
        if (beforeId != null && beforeId < 1) throw bad("Enter a positive asset ID.");
        List<Asset> assets = jdbc.sql("""
                SELECT %s FROM catalog_assets
                WHERE (CAST(:state AS text) IS NULL OR state = :state)
                  AND (CAST(:before AS bigint) IS NULL OR id < :before)
                ORDER BY id DESC LIMIT 26
                """.formatted(ASSET_COLUMNS)).param("state", state == null ? null : state.name())
                .param("before", beforeId).query(Asset.class).list();
        return assets.size() <= 25 ? new Page(assets, null) : new Page(assets.subList(0, 25), assets.get(24).id());
    }

    Asset load(long id) {
        return jdbc.sql("SELECT " + ASSET_COLUMNS + " FROM catalog_assets WHERE id = :id")
                .param("id", id).query(Asset.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Asset not found."));
    }

    @Transactional
    public Asset create(long actor, Candidate candidate) {
        String qid = required(candidate.subjectQid(), 20, "Enter the catalog item's Wikidata QID.");
        if (candidate.kind() == null || candidate.allowedUse() == null || !QID.matcher(qid).matches()) {
            throw bad("Choose an asset kind, allowed use and a valid Wikidata QID.");
        }
        String url = commonsFile(candidate.sourceUrl());
        String author = required(candidate.author(), 200, "Enter the source credit.");
        String license = candidate.license();
        if (license == null || !LICENSES.contains(license)) throw bad("Choose a supported license.");
        String modifications = candidate.modifications() == null || candidate.modifications().isBlank() ? null
                : required(candidate.modifications(), 200, "Enter up to 200 characters for modifications.");
        String catalog = candidate.kind() == Kind.POSTER ? "movies" : "directors";
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM " + catalog + " WHERE wikidata_qid = :qid)")
                .param("qid", qid).query(Boolean.class).single();
        if (!exists) throw bad("That QID is missing from the selected catalog.");
        long id = jdbc.sql("""
                INSERT INTO catalog_assets (kind, subject_qid, source_url, author, license, allowed_use, modifications)
                VALUES (:kind, :qid, :url, :author, :license, :use, :modifications)
                ON CONFLICT (kind, subject_qid, source_url) DO NOTHING RETURNING id
                """).param("kind", candidate.kind().name()).param("qid", qid).param("url", url)
                .param("author", author).param("license", license).param("use", candidate.allowedUse().name())
                .param("modifications", modifications).query(Long.class).optional()
                .orElseThrow(() -> conflict("That source file is already in the register for this item."));
        audit.record(actor, AdminAction.RECORD_CATALOG_ASSET, id, AdminAudit.Result.SUCCEEDED, UUID.randomUUID());
        return load(id);
    }

    @Transactional
    public Asset review(long actor, String sessionId, long id, String token, AdminAction action) {
        confirmations.consume(actor, sessionId, action, id, token);
        String update = switch (action) {
            case APPROVE_CATALOG_ASSET -> """
                UPDATE catalog_assets SET state = 'APPROVED', reviewed_at = statement_timestamp(), reviewed_by = :actor
                WHERE id = :id AND state = 'PENDING'
                """;
            case WITHDRAW_CATALOG_ASSET -> """
                UPDATE catalog_assets SET state = 'WITHDRAWN', withdrawn_at = statement_timestamp(), withdrawn_by = :actor
                WHERE id = :id AND state IN ('PENDING', 'APPROVED')
                """;
            default -> throw new IllegalArgumentException("Unsupported asset decision.");
        };
        if (jdbc.sql(update).param("actor", actor).param("id", id).update() != 1) {
            throw conflict("The asset review state changed. Refresh and review it again.");
        }
        audit.record(actor, action, id, AdminAudit.Result.SUCCEEDED, UUID.randomUUID());
        return load(id);
    }

    private static String commonsFile(String source) {
        String value = required(source, 500, "Enter a Wikimedia Commons file URL.");
        URI url;
        try {
            url = URI.create(value);
        } catch (IllegalArgumentException malformed) {
            throw bad("Enter a valid Wikimedia Commons file URL.");
        }
        String path = url.getPath();
        if (!"https".equals(url.getScheme()) || !"commons.wikimedia.org".equals(url.getHost())
                || url.getPort() != -1 || url.getUserInfo() != null || url.getRawQuery() != null
                || url.getRawFragment() != null || path == null || !path.startsWith("/wiki/File:")
                || path.length() <= "/wiki/File:".length() || path.codePoints().anyMatch(Character::isISOControl)
                || path.indexOf('/', "/wiki/File:".length()) >= 0 || url.toASCIIString().length() > 500) {
            throw bad("Enter an HTTPS Wikimedia Commons file URL without query parameters or a fragment.");
        }
        return url.toASCIIString();
    }

    private static String required(String value, int max, String message) {
        if (value == null || value.isBlank() || value.strip().length() > max
                || value.codePoints().anyMatch(Character::isISOControl)) throw bad(message);
        return value.strip();
    }

    private static ResponseStatusException bad(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    enum Kind { POSTER, PORTRAIT }
    enum AllowedUse { CATALOG_DISPLAY, REFERENCE_ONLY }
    enum State { PENDING, APPROVED, WITHDRAWN }
    record Candidate(Kind kind, String subjectQid, String sourceUrl, String author, String license,
                     AllowedUse allowedUse, String modifications) {}
    record Coverage(long totalFilms, long approvedPosters, long displayedPosters, long totalDirectors,
                    long approvedPortraits, long displayedPortraits) {}
    record Asset(long id, Kind kind, String subjectQid, String sourceUrl, String author, String license,
                 AllowedUse allowedUse, String modifications, State state, OffsetDateTime recordedAt,
                 OffsetDateTime reviewedAt, OffsetDateTime withdrawnAt, boolean hasLocalCopy) {}
    record Page(List<Asset> items, Long nextBeforeId) {}
}
