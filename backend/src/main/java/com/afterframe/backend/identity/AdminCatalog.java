package com.afterframe.backend.identity;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
class AdminCatalog {
    private static final int PAGE_SIZE = 25;
    private static final Set<String> FILM_FIELDS = Set.of("revision", "title", "originalTitle", "year", "runtimeMinutes");
    private static final Set<String> DIRECTOR_FIELDS = Set.of("revision", "name");
    private static final String FILMS = """
            SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes,
                   m.catalog_revision, m.editorial_fields, m.edited_at,
                   (SELECT count(*) FROM movie_directors md WHERE md.movie_id = m.id) AS director_count,
                   (SELECT s.retrieved_at FROM wikidata_catalog_sources s WHERE s.qid = m.wikidata_qid) AS source_retrieved_at
            FROM movies m
            """;
    private static final String DIRECTORS = """
            SELECT d.id, d.wikidata_qid, d.display_name, d.catalog_revision, d.editorial_fields, d.edited_at,
                   (SELECT count(*) FROM movie_directors md WHERE md.director_id = d.id) AS film_count,
                   (SELECT s.retrieved_at FROM wikidata_catalog_sources s WHERE s.qid = d.wikidata_qid) AS source_retrieved_at
            FROM directors d
            """;
    private static final String FILM_FILTER = """
            WHERE (:query = '' OR lower(m.wikidata_qid) = lower(:query)
                 OR strpos(lower(m.title), lower(:query)) > 0
                 OR strpos(lower(m.original_title), lower(:query)) > 0
                 OR EXISTS (SELECT 1 FROM movie_title_variants v
                            WHERE v.movie_id = m.id AND strpos(lower(v.title), lower(:query)) > 0))
            """;
    private static final String DIRECTOR_FILTER = """
            WHERE (:query = '' OR lower(d.wikidata_qid) = lower(:query)
                 OR strpos(lower(d.display_name), lower(:query)) > 0)
            """;
    private final JdbcClient jdbc;
    private final AdminAudit audit;

    AdminCatalog(JdbcClient jdbc, AdminAudit audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Film> films(String query, Quality quality, int page) {
        int current = pageNumber(page);
        String term = search(query);
        String where = FILM_FILTER + (quality == null ? "" : " AND " + quality.predicate);
        long total = jdbc.sql("SELECT count(*) FROM movies m " + where)
                .param("query", term).query(Long.class).single();
        long offset = (long) current * PAGE_SIZE;
        List<Film> films = total == 0 || offset >= total ? List.of()
                : jdbc.sql(FILMS + where + " ORDER BY m.id DESC LIMIT :limit OFFSET :offset")
                        .param("query", term).param("limit", PAGE_SIZE).param("offset", offset)
                        .query((row, index) -> film(row)).list();
        return page(films, current, total);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Director> directors(String query, int page) {
        int current = pageNumber(page);
        String term = search(query);
        long total = jdbc.sql("SELECT count(*) FROM directors d " + DIRECTOR_FILTER)
                .param("query", term).query(Long.class).single();
        long offset = (long) current * PAGE_SIZE;
        List<Director> directors = total == 0 || offset >= total ? List.of()
                : jdbc.sql(DIRECTORS + DIRECTOR_FILTER + " ORDER BY d.id DESC LIMIT :limit OFFSET :offset")
                        .param("query", term).param("limit", PAGE_SIZE).param("offset", offset)
                        .query((row, index) -> director(row)).list();
        return page(directors, current, total);
    }

    Film film(long id) {
        return film(id, false);
    }

    private Film film(long id, boolean lock) {
        return jdbc.sql(FILMS + " WHERE m.id = :id" + (lock ? " FOR UPDATE OF m" : ""))
                .param("id", id).query((row, index) -> film(row)).optional()
                .orElseThrow(() -> missing("Film"));
    }

    Director director(long id) {
        return director(id, false);
    }

    private Director director(long id, boolean lock) {
        return jdbc.sql(DIRECTORS + " WHERE d.id = :id" + (lock ? " FOR UPDATE OF d" : ""))
                .param("id", id).query((row, index) -> director(row)).optional()
                .orElseThrow(() -> missing("Director"));
    }

    @Transactional
    public Film editFilm(IdentitySecurity.MemberPrincipal actor, long id, Map<String, JsonNode> patch) {
        requireAdministrator(actor);
        Film current = film(id, true);
        validatePatch(patch, FILM_FIELDS, current.revision());
        String title = text(patch, "title", current.title(), false);
        String original = text(patch, "originalTitle", current.originalTitle(), true);
        Integer year = number(patch, "year", current.year());
        Integer runtime = number(patch, "runtimeMinutes", current.runtimeMinutes());
        var changed = new ArrayList<String>();
        if (!Objects.equals(title, current.title())) changed.add("title");
        if (!Objects.equals(original, current.originalTitle())) changed.add("originalTitle");
        if (!Objects.equals(year, current.year())) changed.add("year");
        if (!Objects.equals(runtime, current.runtimeMinutes())) changed.add("runtimeMinutes");
        if (changed.isEmpty()) return current;
        jdbc.sql("""
                UPDATE movies SET title = :title, original_title = :original, year = :year, runtime_minutes = :runtime,
                    editorial_fields = ARRAY(SELECT DISTINCT unnest(editorial_fields || string_to_array(:changes, ',')) ORDER BY 1),
                    edited_at = statement_timestamp()
                WHERE id = :id
                """).param("id", id).param("title", title).param("original", original)
                .param("year", year).param("runtime", runtime).param("changes", String.join(",", changed)).update();
        audit.record(actor.id(), AdminAction.EDIT_MOVIE, id, AdminAudit.Result.SUCCEEDED, UUID.randomUUID());
        return film(id);
    }

    @Transactional
    public Director editDirector(IdentitySecurity.MemberPrincipal actor, long id, Map<String, JsonNode> patch) {
        requireAdministrator(actor);
        Director current = director(id, true);
        validatePatch(patch, DIRECTOR_FIELDS, current.revision());
        String name = text(patch, "name", current.name(), false);
        if (name.equals(current.name())) return current;
        jdbc.sql("""
                UPDATE directors SET display_name = :name, editorial_fields = ARRAY['name'],
                    edited_at = statement_timestamp() WHERE id = :id
                """).param("id", id).param("name", name).update();
        audit.record(actor.id(), AdminAction.EDIT_DIRECTOR, id, AdminAudit.Result.SUCCEEDED, UUID.randomUUID());
        return director(id);
    }

    private void requireAdministrator(IdentitySecurity.MemberPrincipal actor) {
        jdbc.sql("""
                SELECT id FROM users WHERE id = :id AND credential_version = :version
                    AND role = 'ADMIN' AND status = 'ACTIVE' FOR SHARE
                """).param("id", actor.id()).param("version", actor.credentialVersion()).query(Long.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "An active administrator is required."));
    }

    private static void validatePatch(Map<String, JsonNode> patch, Set<String> fields, long revision) {
        JsonNode version = patch.get("revision");
        if (!fields.containsAll(patch.keySet()) || patch.size() < 2 || version == null
                || !version.isIntegralNumber() || !version.canConvertToLong() || version.longValue() < 0) {
            throw badInput("Send the current revision and supported catalog fields.");
        }
        if (version.longValue() != revision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This catalog entry has changed. Reload it before saving.");
        }
    }

    private static String text(Map<String, JsonNode> patch, String field, String existing, boolean optional) {
        if (!patch.containsKey(field)) return existing;
        JsonNode value = patch.get(field);
        if ((value == null || value.isNull()) && optional) return null;
        if (value == null || !value.isString() || value.stringValue().isBlank()
                || value.stringValue().length() > 512 || value.stringValue().chars().anyMatch(Character::isISOControl)) {
            throw badInput("Enter catalog text between 1 and 512 characters.");
        }
        return value.stringValue().strip();
    }

    private static Integer number(Map<String, JsonNode> patch, String field, Integer existing) {
        if (!patch.containsKey(field)) return existing;
        JsonNode value = patch.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1) {
            throw badInput("Enter a valid positive whole number or leave the value unknown.");
        }
        return value.intValue();
    }

    private static String search(String query) {
        String term = query == null ? "" : query.strip();
        if (term.length() > 254) throw badInput("Search terms must be 254 characters or fewer.");
        return term;
    }

    private static int pageNumber(int page) {
        if (page < 0) throw badInput("Page must be zero or greater.");
        return page;
    }

    private static <T> Page<T> page(List<T> entries, int page, long total) {
        long totalPages = Math.ceilDiv(total, PAGE_SIZE);
        return new Page<>(entries, page, PAGE_SIZE, (long) page + 1 < totalPages, total, totalPages);
    }

    private static Film film(ResultSet row) throws SQLException {
        return new Film(row.getLong("id"), row.getString("wikidata_qid"), row.getLong("catalog_revision"),
                row.getString("title"), row.getString("original_title"), row.getObject("year", Integer.class),
                row.getObject("runtime_minutes", Integer.class), row.getLong("director_count"), provenance(row));
    }

    private static Director director(ResultSet row) throws SQLException {
        return new Director(row.getLong("id"), row.getString("wikidata_qid"), row.getLong("catalog_revision"),
                row.getString("display_name"), row.getLong("film_count"), provenance(row));
    }

    private static Provenance provenance(ResultSet row) throws SQLException {
        return new Provenance(List.of((String[]) row.getArray("editorial_fields").getArray()),
                row.getObject("edited_at", OffsetDateTime.class), row.getObject("source_retrieved_at", OffsetDateTime.class));
    }

    private static ResponseStatusException missing(String type) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, type + " could not be found.");
    }

    private static ResponseStatusException badInput(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }

    enum Quality {
        MISSING_YEAR("m.year IS NULL"),
        MISSING_RUNTIME("m.runtime_minutes IS NULL"),
        MISSING_DIRECTOR("NOT EXISTS (SELECT 1 FROM movie_directors md WHERE md.movie_id = m.id)"),
        POSSIBLE_DUPLICATE("""
                m.year IS NOT NULL AND EXISTS (
                    SELECT 1 FROM movies other
                    WHERE other.id <> m.id AND other.year = m.year AND lower(btrim(other.title)) = lower(btrim(m.title))
                )
                """);

        final String predicate;
        Quality(String predicate) { this.predicate = predicate; }
    }

    record Film(long id, String wikidataQid, long revision, String title, String originalTitle,
                Integer year, Integer runtimeMinutes, long directorCount, Provenance provenance) {}
    record Director(long id, String wikidataQid, long revision, String name, long filmCount,
                    Provenance provenance) {}
    record Provenance(List<String> editorialFields, OffsetDateTime editedAt, OffsetDateTime sourceRetrievedAt) {}
    record Page<T>(List<T> items, int page, int size, boolean hasMore, long totalItems, long totalPages) {}
}
