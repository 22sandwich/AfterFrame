package com.afterframe.backend.catalog;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("local-db & !wikidata-import")
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class CatalogQueries {
    private static final String SEARCH_FILTER = """
            FROM movies m
            WHERE (:year IS NULL OR m.year = :year)
              AND (
                strpos(lower(m.title), lower(:query)) > 0
                OR strpos(lower(m.original_title), lower(:query)) > 0
                OR EXISTS (
                    SELECT 1 FROM movie_title_variants v
                    WHERE v.movie_id = m.id AND strpos(lower(v.title), lower(:query)) > 0
                )
              )
            """;
    private static final String CANDIDATE_FILTER = """
            FROM movies m
            LEFT JOIN user_movies viewing ON viewing.user_id = :owner AND viewing.movie_id = m.id
            WHERE viewing.status IS DISTINCT FROM 'WATCHED'
              AND (:maxRuntime IS NULL OR m.runtime_minutes <= :maxRuntime)
            """;

    private static final String DIRECTOR_FILMS = """
            FROM movie_directors md JOIN movies m ON m.id = md.movie_id
            """;
    private static final String MEMBER_DIRECTOR_FILTER = DIRECTOR_FILMS + """
            LEFT JOIN user_movies r ON r.movie_id = m.id AND r.user_id = :owner
            WHERE md.director_id = :directorId AND (:status IS NULL OR r.status = :status)
            """;

    private final JdbcClient jdbc;

    CatalogQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    CatalogPage browse(int page, int size) {
        long total = jdbc.sql("SELECT count(*) FROM movies").query(Long.class).single();
        var films = jdbc.sql("""
                SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes
                FROM movies m
                ORDER BY m.year DESC NULLS LAST, m.id
                LIMIT :limit OFFSET :offset
                """)
                .param("limit", size)
                .param("offset", (long) page * size)
                .query(this::readFilm).list();
        return catalogPage(films, page, size, total);
    }

    CatalogPage search(String query, Integer year, int page, int size) {
        long total = jdbc.sql("SELECT count(*) " + SEARCH_FILTER)
                .param("query", query).param("year", year, Types.INTEGER).query(Long.class).single();
        var films = jdbc.sql("""
                SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes
                """ + SEARCH_FILTER + """
                ORDER BY (lower(m.title) = lower(:query)) DESC, m.year DESC NULLS LAST, m.id
                LIMIT :limit OFFSET :offset
                """)
                .param("query", query)
                .param("year", year, Types.INTEGER)
                .param("limit", size)
                .param("offset", (long) page * size)
                .query(this::readFilm).list();
        return catalogPage(films, page, size, total);
    }

    private CatalogPage catalogPage(List<Film> films, int page, int size, long total) {
        long totalPages = Math.ceilDiv(total, size);
        return new CatalogPage(summaries(films), page, size, (long) page + 1 < totalPages, total, totalPages);
    }

    Optional<FilmDetails> movie(long id) {
        return jdbc.sql("""
                SELECT id, wikidata_qid, title, original_title, year, runtime_minutes
                FROM movies WHERE id = :id
                """)
                .param("id", id)
                .query(this::readFilm).optional()
                .map(film -> new FilmDetails(summaries(List.of(film)).getFirst(), sources(film.wikidataQid())));
    }

    Optional<DirectorDetails> director(long id, int page, int size) {
        return directorById(id).map(director -> new DirectorDetails(director,
                sources(director.wikidataQid()), collectedFilms(id, page, size)));
    }

    public Optional<MemberDirectorDetails> memberDirector(long owner, long id, String status, int page, int size) {
        return directorById(id).map(director -> {
            long total = jdbc.sql("SELECT count(*) " + MEMBER_DIRECTOR_FILTER)
                    .param("owner", owner).param("directorId", id).param("status", status, Types.VARCHAR)
                    .query(Long.class).single();
            var rows = jdbc.sql("""
                    SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes, r.status
                    """ + MEMBER_DIRECTOR_FILTER + """
                    ORDER BY m.year DESC NULLS LAST, lower(m.title), m.id
                    LIMIT :limit OFFSET :offset
                    """)
                    .param("owner", owner)
                    .param("directorId", id)
                    .param("status", status, Types.VARCHAR)
                    .param("limit", size)
                    .param("offset", (long) page * size)
                    .query((row, index) -> new MemberFilm(readFilm(row, index), row.getString("status"))).list();
            var films = catalogPage(rows.stream().map(MemberFilm::film).toList(), page, size, total);
            var statuses = rows.stream().filter(row -> row.status() != null)
                    .collect(Collectors.toMap(row -> row.film().id(), MemberFilm::status));
            return new MemberDirectorDetails(director,
                    sources(director.wikidataQid()), films, statuses);
        });
    }

    public RecommendationPage recommendationCandidates(long owner, Integer maxRuntimeMinutes, int page, int size) {
        long total = jdbc.sql("SELECT count(*) " + CANDIDATE_FILTER)
                .param("owner", owner).param("maxRuntime", maxRuntimeMinutes, Types.INTEGER)
                .query(Long.class).single();
        var candidates = jdbc.sql("""
                WITH eligible_movies AS (
                    SELECT m.*, viewing.status AS viewing_status
                """ + CANDIDATE_FILTER + """
                ), director_ratings AS (
                    SELECT md.director_id, sum(r.half_stars) AS total, count(*) AS samples
                    FROM movie_ratings r JOIN movie_directors md ON md.movie_id = r.movie_id
                    WHERE r.user_id = :owner
                    GROUP BY md.director_id
                ), watchlist_directors AS (
                    SELECT md.director_id, count(*) AS films
                    FROM user_movies r JOIN movie_directors md ON md.movie_id = r.movie_id
                    WHERE r.user_id = :owner AND r.status = 'WATCHLIST'
                    GROUP BY md.director_id
                ), eligible AS (
                    SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes,
                           CASE WHEN preference.score > 5.5 THEN preference.director_id END AS evidence_director_id,
                           preference.rated_film_count, coalesce(preference.score, 5.5) AS baseline_score,
                           interest.director_id AS watchlist_director_id
                    FROM eligible_movies m
                    LEFT JOIN movie_ratings own ON own.user_id = :owner AND own.movie_id = m.id
                    LEFT JOIN LATERAL (
                        -- Use ratings of other films by each candidate director.
                        SELECT md.director_id,
                               dr.samples - (own.half_stars IS NOT NULL)::int AS rated_film_count,
                               (dr.total - coalesce(own.half_stars, 0))::numeric /
                               nullif(dr.samples - (own.half_stars IS NOT NULL)::int, 0) AS score
                        FROM movie_directors md JOIN director_ratings dr ON dr.director_id = md.director_id
                        WHERE md.movie_id = m.id
                        ORDER BY score DESC NULLS LAST, md.director_id
                        LIMIT 1
                    ) preference ON true
                    LEFT JOIN LATERAL (
                        SELECT min(md.director_id) AS director_id
                        FROM movie_directors md JOIN watchlist_directors wd ON wd.director_id = md.director_id
                        WHERE md.movie_id = m.id
                          AND wd.films > CASE WHEN m.viewing_status = 'WATCHLIST' THEN 1 ELSE 0 END
                    ) interest ON true
                )
                SELECT eligible.*,
                       -- Explain the tie-break only when this film passes an otherwise earlier candidate.
                       CASE WHEN id > min(id) FILTER (WHERE watchlist_director_id IS NULL)
                                        OVER (PARTITION BY baseline_score)
                            THEN watchlist_director_id END AS watchlist_evidence_director_id
                FROM eligible
                ORDER BY baseline_score DESC, (watchlist_director_id IS NOT NULL) DESC, id
                LIMIT :limit OFFSET :offset
                """)
                .param("owner", owner)
                .param("maxRuntime", maxRuntimeMinutes, Types.INTEGER)
                .param("limit", size)
                .param("offset", (long) page * size)
                .query((result, row) -> {
                    Long directorId = result.getObject("evidence_director_id", Long.class);
                    return new RecommendationCandidate(readFilm(result, row),
                            directorId == null ? null : new DirectorEvidence(directorId, result.getLong("rated_film_count")),
                            result.getObject("watchlist_evidence_director_id", Long.class));
                }).list();
        long totalPages = Math.ceilDiv(total, size);
        var evidence = candidates.stream().filter(candidate -> candidate.evidence() != null)
                .collect(Collectors.toMap(candidate -> candidate.film().id(), RecommendationCandidate::evidence));
        var watchlistEvidence = candidates.stream().filter(candidate -> candidate.watchlistDirectorId() != null)
                .collect(Collectors.toMap(candidate -> candidate.film().id(), RecommendationCandidate::watchlistDirectorId));
        var films = summaries(candidates.stream().map(RecommendationCandidate::film).toList());
        return new RecommendationPage(films, page, size, (long) page + 1 < totalPages, total, totalPages,
                maxRuntimeMinutes, evidence, watchlistEvidence);
    }

    private Optional<Director> directorById(long id) {
        return jdbc.sql("""
                SELECT id, wikidata_qid, display_name FROM directors WHERE id = :id
                """)
                .param("id", id)
                .query((result, row) -> new Director(result.getLong("id"), result.getString("display_name"),
                        result.getString("wikidata_qid"))).optional();
    }

    private CatalogPage collectedFilms(long directorId, int page, int size) {
        String filter = DIRECTOR_FILMS + "WHERE md.director_id = :directorId\n";
        long total = jdbc.sql("SELECT count(*) " + filter)
                .param("directorId", directorId).query(Long.class).single();
        var films = jdbc.sql("""
                SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes
                """ + filter + """
                ORDER BY m.year DESC NULLS LAST, lower(m.title), m.id
                LIMIT :limit OFFSET :offset
                """)
                .param("directorId", directorId)
                .param("limit", size)
                .param("offset", (long) page * size)
                .query(this::readFilm).list();
        return catalogPage(films, page, size, total);
    }

    private List<FilmSummary> summaries(List<Film> films) {
        if (films.isEmpty()) {
            return List.of();
        }
        List<Long> ids = films.stream().map(Film::id).toList();
        Map<Long, List<DirectorLink>> links = jdbc.sql("""
                SELECT md.movie_id, d.id, d.display_name
                FROM movie_directors md JOIN directors d ON d.id = md.director_id
                WHERE md.movie_id IN (:ids)
                ORDER BY lower(d.display_name), d.id
                """)
                .param("ids", ids)
                .query((result, row) -> new FilmDirector(result.getLong("movie_id"),
                        new DirectorLink(result.getLong("id"), result.getString("display_name"))))
                .list().stream().collect(Collectors.groupingBy(FilmDirector::movieId,
                        Collectors.mapping(FilmDirector::director, Collectors.toList())));
        return films.stream().map(film -> new FilmSummary(film.id(), film.wikidataQid(), film.title(), film.originalTitle(), film.year(),
                film.runtimeMinutes(), links.getOrDefault(film.id(), List.of()))).toList();
    }

    private List<Source> sources(String qid) {
        if (qid == null) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT source, qid, canonical_url, rights_holder, license, license_url, retrieved_at
                FROM wikidata_catalog_sources WHERE qid = :qid
                """)
                .param("qid", qid)
                .query((result, row) -> new Source(result.getString("source"), result.getString("qid"),
                        result.getString("canonical_url"), result.getString("rights_holder"),
                        result.getString("license"), result.getString("license_url"),
                        result.getObject("retrieved_at", OffsetDateTime.class))).list();
    }

    private Film readFilm(ResultSet result, int row) throws SQLException {
        return new Film(result.getLong("id"), result.getString("wikidata_qid"), result.getString("title"),
                result.getString("original_title"), result.getObject("year", Integer.class),
                result.getObject("runtime_minutes", Integer.class));
    }

    private record Film(long id, String wikidataQid, String title, String originalTitle, Integer year,
                        Integer runtimeMinutes) {}
    private record Director(long id, String name, String wikidataQid) {}
    private record FilmDirector(long movieId, DirectorLink director) {}
    private record MemberFilm(Film film, String status) {}
    private record RecommendationCandidate(Film film, DirectorEvidence evidence, Long watchlistDirectorId) {}

    record DirectorLink(long id, String name) {}
    record FilmSummary(long id, String wikidataQid, String title, String originalTitle, Integer year, Integer runtimeMinutes,
                       List<DirectorLink> directors) {}
    public record CatalogPage(List<FilmSummary> items, int page, int size, boolean hasMore,
                              long totalItems, long totalPages) {}
    record DirectorEvidence(long directorId, long ratedFilmCount) {}
    public record RecommendationPage(List<FilmSummary> items, int page, int size, boolean hasMore,
                                     long totalItems, long totalPages, Integer maxRuntimeMinutes,
                                     Map<Long, DirectorEvidence> directorEvidence,
                                     Map<Long, Long> watchlistEvidence) {}
    record FilmDetails(FilmSummary movie, List<Source> sources) {}
    record DirectorDetails(Director director, List<Source> sources, CatalogPage collectedFilms) {}
    public record MemberDirectorDetails(Director director, List<Source> sources, CatalogPage collectedFilms,
                                        Map<Long, String> viewingStatuses) {}
    record Source(String provider, String itemId, String url, String rightsHolder, String license,
                  String licenseUrl, OffsetDateTime retrievedAt) {}
}
