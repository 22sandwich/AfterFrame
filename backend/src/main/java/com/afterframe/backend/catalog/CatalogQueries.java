package com.afterframe.backend.catalog;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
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
              AND m.media_type = ANY(:mediaTypes)
              AND (
                lower(m.title) LIKE :pattern ESCAPE '\\'
                OR lower(m.original_title) LIKE :pattern ESCAPE '\\'
                OR EXISTS (
                    SELECT 1 FROM movie_title_variants v
                    WHERE v.movie_id = m.id AND lower(v.title) LIKE :pattern ESCAPE '\\'
                )
                OR EXISTS (
                    SELECT 1 FROM movie_directors md
                    JOIN directors d ON d.id = md.director_id
                    WHERE md.movie_id = m.id
                      AND (
                        lower(d.display_name) LIKE :pattern ESCAPE '\\'
                        OR EXISTS (
                            SELECT 1 FROM director_name_variants dv
                            WHERE dv.director_id = d.id AND lower(dv.name) LIKE :pattern ESCAPE '\\'
                        )
                      )
                )
              )
            """;
    private static final String CANDIDATE_FILTER = """
            FROM movies m
            LEFT JOIN user_movies viewing ON viewing.user_id = :owner AND viewing.movie_id = m.id
            WHERE (viewing.status IS NULL OR viewing.status = 'WATCHLIST')
              AND m.media_type = ANY(:mediaTypes)
              AND (:maxRuntime IS NULL OR m.runtime_minutes <= :maxRuntime)
              AND NOT (m.id = ANY(:excludeIds))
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

    public static String[] mediaTypesForScope(String scope) {
        if (scope == null || scope.isBlank()) return new String[] { "MOVIE" };
        return switch (scope.strip().toUpperCase(Locale.ROOT)) {
            case "ALL" -> new String[] { "MOVIE", "TV_SERIES", "ANIME", "DOCUMENTARY" };
            case "SERIES" -> new String[] { "TV_SERIES", "ANIME", "DOCUMENTARY" };
            case "TV_SERIES" -> new String[] { "TV_SERIES" };
            case "ANIME" -> new String[] { "ANIME" };
            case "DOCUMENTARY" -> new String[] { "DOCUMENTARY" };
            default -> new String[] { "MOVIE" };
        };
    }

    CatalogPage browse(int page, int size) {
        return browse("MOVIE", "latest", page, size);
    }

    CatalogPage browse(String mediaType, int page, int size) {
        return browse(mediaType, "latest", page, size);
    }

    CatalogPage browse(String mediaType, String sort, int page, int size) {
        String[] types = mediaTypesForScope(mediaType);
        long total = jdbc.sql("SELECT count(*) FROM movies WHERE media_type = ANY(:mediaTypes)")
                .param("mediaTypes", types).query(Long.class).single();
        String normalizedSort = sort == null ? "latest" : sort.strip().toLowerCase(Locale.ROOT);
        String sql = switch (normalizedSort) {
            case "rating" -> """
                    SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes
                    FROM movies m
                    LEFT JOIN movie_imdb_ratings imdb ON imdb.movie_id = m.id
                    WHERE m.media_type = ANY(:mediaTypes)
                    ORDER BY CASE WHEN imdb.movie_id IS NOT NULL
                                  THEN (imdb.num_votes * imdb.average_rating + 2000.0 * 6.5) / (imdb.num_votes + 2000.0)
                                  ELSE 0.0 END DESC,
                             COALESCE(imdb.num_votes, 0) DESC,
                             m.id ASC
                    LIMIT :limit OFFSET :offset
                    """;
            case "popular" -> """
                    SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes
                    FROM movies m
                    LEFT JOIN movie_imdb_ratings imdb ON imdb.movie_id = m.id
                    WHERE m.media_type = ANY(:mediaTypes)
                    ORDER BY COALESCE(imdb.num_votes, 0) DESC,
                             COALESCE(imdb.average_rating, 0.0) DESC,
                             m.id ASC
                    LIMIT :limit OFFSET :offset
                    """;
            default -> """
                    SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes
                    FROM movies m
                    WHERE m.media_type = ANY(:mediaTypes)
                    ORDER BY m.year DESC NULLS LAST, m.id
                    LIMIT :limit OFFSET :offset
                    """;
        };
        var films = jdbc.sql(sql)
                .param("mediaTypes", types)
                .param("limit", size)
                .param("offset", (long) page * size)
                .query(this::readFilm).list();
        return catalogPage(films, page, size, total);
    }

    CatalogPage search(String query, Integer year, int page, int size) {
        return search(query, year, "ALL", page, size);
    }

    CatalogPage search(String query, Integer year, String mediaType, int page, int size) {
        String[] types = mediaTypesForScope(mediaType == null || mediaType.isBlank() ? "ALL" : mediaType);
        String pattern = "%" + escapeLike(query.toLowerCase(Locale.ROOT)) + "%";
        long total = jdbc.sql("SELECT count(*) " + SEARCH_FILTER)
                .param("mediaTypes", types)
                .param("pattern", pattern).param("year", year, Types.INTEGER).query(Long.class).single();
        var films = jdbc.sql("""
                SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes
                """ + SEARCH_FILTER + """
                ORDER BY (lower(m.title) = lower(:query)) DESC,
                         EXISTS (
                             SELECT 1 FROM movie_directors md
                             JOIN directors d ON d.id = md.director_id
                             WHERE md.movie_id = m.id
                               AND (
                                 lower(d.display_name) = lower(:query)
                                 OR EXISTS (
                                     SELECT 1 FROM director_name_variants dv
                                     WHERE dv.director_id = d.id AND lower(dv.name) = lower(:query)
                                 )
                               )
                         ) DESC,
                         m.year DESC NULLS LAST, m.id
                LIMIT :limit OFFSET :offset
                """)
                .param("mediaTypes", types)
                .param("query", query)
                .param("pattern", pattern)
                .param("year", year, Types.INTEGER)
                .param("limit", size)
                .param("offset", (long) page * size)
                .query(this::readFilm).list();
        return catalogPage(films, page, size, total);
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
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
                .map(film -> {
                    var features = jdbc.sql("""
                            SELECT feature_type, label
                            FROM movie_features
                            WHERE movie_id = :id AND feature_type IN ('GENRE', 'COUNTRY')
                            ORDER BY label ASC
                            """)
                            .param("id", id)
                            .query((rs, row) -> Map.entry(rs.getString("feature_type"), rs.getString("label")))
                            .list();
                    var seenGenres = new java.util.LinkedHashMap<String, String>();
                    var seenCountries = new java.util.LinkedHashMap<String, String>();
                    for (var entry : features) {
                        String raw = entry.getValue();
                        if (raw == null || raw.isBlank()) continue;
                        String trimmed = raw.strip();
                        String key = trimmed.toLowerCase(Locale.ROOT);
                        if ("GENRE".equals(entry.getKey())) {
                            if (seenGenres.size() < 8) seenGenres.putIfAbsent(key, trimmed);
                        } else if ("COUNTRY".equals(entry.getKey())) {
                            if (seenCountries.size() < 5) seenCountries.putIfAbsent(key, trimmed);
                        }
                    }
                    return new FilmDetails(
                            summaries(List.of(film)).getFirst(),
                            sources(film.wikidataQid()),
                            List.copyOf(seenGenres.values()),
                            List.copyOf(seenCountries.values()));
                });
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
        return recommendationCandidates(owner, maxRuntimeMinutes, List.of(), "MOVIE", page, size);
    }

    public RecommendationPage recommendationCandidates(long owner, Integer maxRuntimeMinutes, List<Long> excludeIds,
                                                       int page, int size) {
        return recommendationCandidates(owner, maxRuntimeMinutes, excludeIds, "MOVIE", page, size);
    }

    public RecommendationPage recommendationCandidates(long owner, Integer maxRuntimeMinutes, List<Long> excludeIds,
                                                       String mediaScope, int page, int size) {
        String[] types = mediaTypesForScope(mediaScope);
        Integer categoryRated = jdbc.sql("""
                SELECT count(*) FROM movie_ratings r
                JOIN movies m ON m.id = r.movie_id
                WHERE r.user_id = :owner AND m.media_type = ANY(:mediaTypes)
                """)
                .param("owner", owner)
                .param("mediaTypes", types)
                .query(Integer.class).single();
        String[] tasteTypes = (categoryRated != null && categoryRated >= 3)
                ? types
                : mediaTypesForScope("ALL");
        Long[] excluded = excludeIds == null || excludeIds.isEmpty()
                ? new Long[0]
                : excludeIds.toArray(Long[]::new);
        long total = jdbc.sql("SELECT count(*) " + CANDIDATE_FILTER)
                .param("owner", owner)
                .param("mediaTypes", types)
                .param("maxRuntime", maxRuntimeMinutes, Types.INTEGER)
                .param("excludeIds", excluded)
                .query(Long.class).single();
        var candidates = jdbc.sql("""
                WITH eligible_movies AS (
                    SELECT m.*, viewing.status AS viewing_status
                """ + CANDIDATE_FILTER + """
                ), director_ratings AS (
                    SELECT md.director_id, sum(r.half_stars) AS total, count(*) AS samples
                    FROM movie_ratings r
                    JOIN movies m ON m.id = r.movie_id
                    JOIN movie_directors md ON md.movie_id = r.movie_id
                    WHERE r.user_id = :owner AND m.media_type = ANY(:tasteTypes)
                    GROUP BY md.director_id
                ), feature_ratings AS (
                    SELECT f.feature_type, f.wikidata_qid, max(f.label) AS label,
                           sum(r.half_stars) AS total, count(*) AS samples
                    FROM movie_ratings r
                    JOIN movies m ON m.id = r.movie_id
                    JOIN movie_features f ON f.movie_id = r.movie_id
                    WHERE r.user_id = :owner AND m.media_type = ANY(:tasteTypes)
                    GROUP BY f.feature_type, f.wikidata_qid
                ), decade_ratings AS (
                    SELECT (m.year / 10) * 10 AS decade, sum(r.half_stars) AS total, count(*) AS samples
                    FROM movie_ratings r JOIN movies m ON m.id = r.movie_id
                    WHERE r.user_id = :owner AND m.year IS NOT NULL AND m.media_type = ANY(:tasteTypes)
                    GROUP BY (m.year / 10) * 10
                ), watchlist_directors AS (
                    SELECT md.director_id, count(*) AS films
                    FROM user_movies r
                    JOIN movies m ON m.id = r.movie_id
                    JOIN movie_directors md ON md.movie_id = r.movie_id
                    WHERE r.user_id = :owner AND r.status = 'WATCHLIST' AND m.media_type = ANY(:tasteTypes)
                    GROUP BY md.director_id
                ), primary_dirs AS (
                    SELECT md.movie_id, min(md.director_id) AS director_id
                    FROM movie_directors md
                    JOIN eligible_movies em ON em.id = md.movie_id
                    GROUP BY md.movie_id
                ), dir_pref AS (
                    SELECT DISTINCT ON (md.movie_id)
                           md.movie_id,
                           md.director_id,
                           dr.samples - (own.half_stars IS NOT NULL)::int AS rated_film_count,
                           ((dr.total - coalesce(own.half_stars, 0)) + 2.0 * 5.5) /
                           ((dr.samples - (own.half_stars IS NOT NULL)::int) + 2.0) AS smoothed_score
                    FROM movie_directors md
                    JOIN director_ratings dr ON dr.director_id = md.director_id
                    JOIN eligible_movies em ON em.id = md.movie_id
                    LEFT JOIN movie_ratings own ON own.user_id = :owner AND own.movie_id = md.movie_id
                    WHERE dr.samples - (own.half_stars IS NOT NULL)::int > 0
                    ORDER BY md.movie_id, smoothed_score DESC, md.director_id
                ), feat_scored AS (
                    SELECT f.movie_id, f.feature_type, f.wikidata_qid, fr.label,
                           fr.samples - (own.half_stars IS NOT NULL)::int AS samples,
                           ((((fr.total - coalesce(own.half_stars, 0)) + 2.0 * 5.5)
                             / ((fr.samples - (own.half_stars IS NOT NULL)::int) + 2.0)) - 1.0) / 9.0 AS norm_score
                    FROM movie_features f
                    JOIN feature_ratings fr ON fr.feature_type = f.feature_type AND fr.wikidata_qid = f.wikidata_qid
                    JOIN eligible_movies em ON em.id = f.movie_id
                    LEFT JOIN movie_ratings own ON own.user_id = :owner AND own.movie_id = f.movie_id
                    WHERE fr.samples - (own.half_stars IS NOT NULL)::int > 0
                ), feat_match AS (
                    SELECT movie_id,
                           avg(norm_score) AS avg_norm,
                           (array_agg(feature_type ORDER BY (lower(label) IN ('drama', 'drama film', 'english', 'united states', 'united states of america')) ASC, norm_score DESC, samples DESC, wikidata_qid) FILTER (WHERE norm_score > 0.55))[1] AS best_type,
                           (array_agg(label ORDER BY (lower(label) IN ('drama', 'drama film', 'english', 'united states', 'united states of america')) ASC, norm_score DESC, samples DESC, wikidata_qid) FILTER (WHERE norm_score > 0.55))[1] AS best_label,
                           (array_agg(samples ORDER BY (lower(label) IN ('drama', 'drama film', 'english', 'united states', 'united states of america')) ASC, norm_score DESC, samples DESC, wikidata_qid) FILTER (WHERE norm_score > 0.55))[1] AS best_count
                    FROM feat_scored
                    GROUP BY movie_id
                ), wl_pref AS (
                    SELECT md.movie_id, min(md.director_id) AS director_id
                    FROM movie_directors md
                    JOIN watchlist_directors wd ON wd.director_id = md.director_id
                    JOIN eligible_movies em ON em.id = md.movie_id
                    WHERE wd.films > CASE WHEN em.viewing_status = 'WATCHLIST' THEN 1 ELSE 0 END
                    GROUP BY md.movie_id
                ), scored AS (
                    SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes,
                           primary_dir.director_id AS primary_director_id,
                           CASE WHEN preference.smoothed_score > 5.5 THEN preference.director_id END AS evidence_director_id,
                           preference.rated_film_count,
                           interest.director_id AS watchlist_director_id,
                           feat_match.best_type AS feature_type,
                           feat_match.best_label AS feature_label,
                           feat_match.best_count AS feature_matched_count,
                           imdb.average_rating AS imdb_rating,
                           imdb.num_votes AS imdb_votes,
                           CASE WHEN imdb.num_votes >= 10000
                                 AND ((imdb.num_votes * imdb.average_rating + 5000.0 * 7.0) / (imdb.num_votes + 5000.0)) >= 7.5
                                THEN true ELSE false END AS show_imdb_evidence,
                           CASE WHEN preference.smoothed_score IS NOT NULL THEN (preference.smoothed_score - 1.0) / 9.0 END AS dir_norm,
                           feat_match.avg_norm AS feat_norm,
                           CASE WHEN imdb.movie_id IS NOT NULL
                                THEN LEAST(1.0, GREATEST(0.0,
                                     (((imdb.num_votes * imdb.average_rating + 5000.0 * 7.0) / (imdb.num_votes + 5000.0)) - 4.0) / 6.0))
                           END AS imdb_norm,
                           CASE WHEN era.samples IS NOT NULL AND (era.samples - (own.half_stars IS NOT NULL AND m.year IS NOT NULL)::int) > 0
                                THEN ((((era.total - CASE WHEN own.half_stars IS NOT NULL AND m.year IS NOT NULL THEN own.half_stars ELSE 0 END) + 2.0 * 5.5)
                                      / ((era.samples - (own.half_stars IS NOT NULL AND m.year IS NOT NULL)::int) + 2.0)) - 1.0) / 9.0
                           END AS era_norm
                    FROM eligible_movies m
                    LEFT JOIN movie_ratings own ON own.user_id = :owner AND own.movie_id = m.id
                    LEFT JOIN movie_imdb_ratings imdb ON imdb.movie_id = m.id
                    LEFT JOIN decade_ratings era ON m.year IS NOT NULL AND era.decade = (m.year / 10) * 10
                    LEFT JOIN primary_dirs primary_dir ON primary_dir.movie_id = m.id
                    LEFT JOIN dir_pref preference ON preference.movie_id = m.id
                    LEFT JOIN feat_match ON feat_match.movie_id = m.id
                    LEFT JOIN wl_pref interest ON interest.movie_id = m.id
                ), weighted AS (
                    SELECT s.*,
                           0.5
                           + coalesce((s.dir_norm - 0.5) * 0.45, 0)
                           + coalesce((s.feat_norm - 0.5) * 0.35, 0)
                           + (CASE WHEN s.watchlist_director_id IS NOT NULL AND s.dir_norm IS NULL THEN 0.065 ELSE 0 END)
                           + coalesce((s.era_norm - 0.5) * 0.15, 0)
                           + coalesce((s.imdb_norm - 0.5) * 0.10, 0) AS final_score
                    FROM scored s
                ), diversified AS (
                    SELECT w.*,
                           CASE WHEN w.final_score > 0.5 THEN 0
                                WHEN w.final_score = 0.5 THEN 1
                                ELSE 2 END AS score_tier,
                           CASE WHEN w.final_score <= 0.5 OR w.primary_director_id IS NULL THEN 0
                                ELSE ((row_number() OVER (
                                    PARTITION BY (w.final_score > 0.5), w.primary_director_id
                                    ORDER BY w.final_score DESC, (w.watchlist_director_id IS NOT NULL) DESC, w.id
                                ) - 1) / 2)
                           END AS director_wave
                    FROM weighted w
                )
                SELECT d.*,
                       CASE WHEN d.watchlist_director_id IS NOT NULL AND d.dir_norm IS NULL
                            THEN d.watchlist_director_id END AS watchlist_evidence_director_id
                FROM diversified d
                ORDER BY d.score_tier ASC, d.director_wave ASC, d.final_score DESC,
                         (d.watchlist_director_id IS NOT NULL) DESC, d.id ASC
                LIMIT :limit OFFSET :offset
                """)
                .param("owner", owner)
                .param("mediaTypes", types)
                .param("tasteTypes", tasteTypes)
                .param("maxRuntime", maxRuntimeMinutes, Types.INTEGER)
                .param("excludeIds", excluded)
                .param("limit", size)
                .param("offset", (long) page * size)
                .query((result, row) -> {
                    Long directorId = result.getObject("evidence_director_id", Long.class);
                    String featureType = result.getString("feature_type");
                    String featureLabel = result.getString("feature_label");
                    Long featureCount = result.getObject("feature_matched_count", Long.class);
                    FeatureEvidence featureEvidence = featureType != null && featureLabel != null && featureCount != null
                            ? new FeatureEvidence(featureType, featureLabel, featureCount) : null;
                    QualityPriorEvidence qualityPrior = result.getBoolean("show_imdb_evidence")
                            ? new QualityPriorEvidence(result.getBigDecimal("imdb_rating"), result.getInt("imdb_votes"))
                            : null;
                    return new RecommendationCandidate(readFilm(result, row),
                            directorId == null ? null : new DirectorEvidence(directorId, result.getLong("rated_film_count")),
                            result.getObject("watchlist_evidence_director_id", Long.class),
                            featureEvidence, qualityPrior);
                }).list();
        long totalPages = Math.ceilDiv(total, size);
        var evidence = candidates.stream().filter(candidate -> candidate.evidence() != null)
                .collect(Collectors.toMap(candidate -> candidate.film().id(), RecommendationCandidate::evidence));
        var watchlistEvidence = candidates.stream().filter(candidate -> candidate.watchlistDirectorId() != null)
                .collect(Collectors.toMap(candidate -> candidate.film().id(), RecommendationCandidate::watchlistDirectorId));
        var featureEvidence = candidates.stream().filter(candidate -> candidate.featureEvidence() != null)
                .collect(Collectors.toMap(candidate -> candidate.film().id(), RecommendationCandidate::featureEvidence));
        var qualityPriorEvidence = candidates.stream().filter(candidate -> candidate.qualityPrior() != null)
                .collect(Collectors.toMap(candidate -> candidate.film().id(), RecommendationCandidate::qualityPrior));
        var films = summaries(candidates.stream().map(RecommendationCandidate::film).toList());
        return new RecommendationPage(films, page, size, (long) page + 1 < totalPages, total, totalPages,
                maxRuntimeMinutes, evidence, watchlistEvidence, featureEvidence, qualityPriorEvidence);
    }

    public List<TasteSignal> memberTasteProfile(long owner, int limit) {
        return memberTasteProfile(owner, "ALL", limit);
    }

    public List<TasteSignal> memberTasteProfile(long owner, String mediaScope, int limit) {
        String[] types = mediaTypesForScope(mediaScope == null || mediaScope.isBlank() ? "ALL" : mediaScope);
        Integer categoryRated = jdbc.sql("""
                SELECT count(*) FROM movie_ratings r
                JOIN movies m ON m.id = r.movie_id
                WHERE r.user_id = :owner AND m.media_type = ANY(:mediaTypes)
                """)
                .param("owner", owner)
                .param("mediaTypes", types)
                .query(Integer.class).single();
        String[] tasteTypes = (categoryRated != null && categoryRated >= 3)
                ? types
                : mediaTypesForScope("ALL");
        return jdbc.sql("""
                SELECT m.id, m.title, m.year,
                       (SELECT string_agg(d.display_name, ', ' ORDER BY lower(d.display_name), d.id)
                        FROM movie_directors md JOIN directors d ON d.id = md.director_id
                        WHERE md.movie_id = m.id) AS directors,
                       um.status,
                       mr.half_stars
                FROM movies m
                LEFT JOIN user_movies um ON um.movie_id = m.id AND um.user_id = :owner
                LEFT JOIN movie_ratings mr ON mr.movie_id = m.id AND mr.user_id = :owner
                WHERE m.media_type = ANY(:tasteTypes)
                  AND (um.movie_id IS NOT NULL OR mr.movie_id IS NOT NULL)
                ORDER BY (mr.half_stars IS NOT NULL) DESC,
                         coalesce(mr.half_stars, 0) DESC,
                         coalesce(um.updated_at, '-infinity'::timestamptz) DESC,
                         m.id ASC
                LIMIT :limit
                """)
                .param("owner", owner)
                .param("tasteTypes", tasteTypes)
                .param("limit", limit)
                .query((row, index) -> new TasteSignal(
                        row.getLong("id"),
                        row.getString("title"),
                        row.getObject("year", Integer.class),
                        row.getString("directors"),
                        row.getString("status"),
                        row.getObject("half_stars", Integer.class)))
                .list();
    }

    public String memberTasteFingerprint(long owner) {
        return jdbc.sql("""
                SELECT concat_ws('|',
                    (SELECT count(*) FROM user_movies WHERE user_id = :owner),
                    coalesce((SELECT extract(epoch FROM max(updated_at))::text FROM user_movies WHERE user_id = :owner), '0'),
                    coalesce((SELECT string_agg(movie_id || ':' || half_stars, ',' ORDER BY movie_id) FROM movie_ratings WHERE user_id = :owner), '')
                )
                """)
                .param("owner", owner)
                .query(String.class)
                .single();
    }

    public Map<Long, List<String>> candidateGenres(List<Long> movieIds) {
        if (movieIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                SELECT movie_id, label
                FROM movie_features
                WHERE movie_id IN (:ids) AND feature_type = 'GENRE'
                ORDER BY movie_id, label
                """)
                .param("ids", movieIds)
                .query((row, index) -> Map.entry(row.getLong("movie_id"), row.getString("label")))
                .list().stream()
                .collect(Collectors.groupingBy(Map.Entry::getKey,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
    }

    public List<FilmSummary> askCandidates(long owner, Integer maxRuntimeMinutes, Integer minYear, Integer maxYear,
                                           List<String> languages, List<String> countries,
                                           List<String> keywords, List<String> suggestedTitles, int limit) {
        return askCandidates(owner, maxRuntimeMinutes, minYear, maxYear, languages, countries, keywords, suggestedTitles, "MOVIE", limit);
    }

    public List<FilmSummary> askCandidates(long owner, Integer maxRuntimeMinutes, Integer minYear, Integer maxYear,
                                           List<String> languages, List<String> countries,
                                           List<String> keywords, List<String> suggestedTitles,
                                           String mediaScope, int limit) {
        String[] types = mediaTypesForScope(mediaScope);
        String[] normalizedLanguages = normalizeTerms(languages, 3);
        String[] normalizedCountries = normalizeTerms(countries, 10);
        String[] normalizedKeywords = normalizeTerms(keywords, 5);
        String[] normalizedTitles = normalizeTerms(suggestedTitles, 20);
        var films = jdbc.sql("""
                WITH kw AS (
                    SELECT unnest(CAST(:keywords AS text[])) AS term
                ), matched AS (
                    SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes,
                           (cardinality(CAST(:suggestedTitles AS text[])) > 0 AND (
                               lower(m.title) = ANY(CAST(:suggestedTitles AS text[]))
                               OR lower(coalesce(m.original_title, '')) = ANY(CAST(:suggestedTitles AS text[]))
                               OR EXISTS (
                                   SELECT 1 FROM movie_title_variants vt
                                   WHERE vt.movie_id = m.id AND lower(vt.title) = ANY(CAST(:suggestedTitles AS text[]))
                               )
                           )) AS title_suggested,
                           (SELECT count(DISTINCT kw.term) FROM kw
                            WHERE strpos(lower(m.title), kw.term) > 0
                               OR strpos(lower(coalesce(m.original_title, '')), kw.term) > 0
                               OR EXISTS (
                                   SELECT 1 FROM movie_features f
                                   WHERE f.movie_id = m.id AND strpos(lower(f.label), kw.term) > 0
                               )
                               OR EXISTS (
                                   SELECT 1 FROM movie_directors md JOIN directors d ON d.id = md.director_id
                                   WHERE md.movie_id = m.id AND strpos(lower(d.display_name), kw.term) > 0
                               )
                               OR EXISTS (
                                   SELECT 1 FROM movie_title_variants v
                                   WHERE v.movie_id = m.id AND strpos(lower(v.title), kw.term) > 0
                               )
                           ) AS keyword_hits,
                           CASE WHEN imdb.movie_id IS NOT NULL
                                THEN (imdb.num_votes * imdb.average_rating + 5000.0 * 7.0) / (imdb.num_votes + 5000.0)
                                ELSE 6.5 END AS quality_score
                    FROM movies m
                    LEFT JOIN user_movies viewing ON viewing.user_id = :owner AND viewing.movie_id = m.id
                    LEFT JOIN movie_imdb_ratings imdb ON imdb.movie_id = m.id
                    WHERE (viewing.status IS NULL OR viewing.status = 'WATCHLIST')
                      AND m.media_type = ANY(:mediaTypes)
                      AND (:maxRuntime IS NULL OR m.runtime_minutes <= :maxRuntime)
                      AND (:minYear IS NULL OR m.year >= :minYear)
                      AND (:maxYear IS NULL OR m.year <= :maxYear)
                      AND (cardinality(CAST(:languages AS text[])) = 0 OR EXISTS (
                          SELECT 1 FROM movie_features fl
                          WHERE fl.movie_id = m.id AND fl.feature_type = 'LANGUAGE'
                            AND EXISTS (
                                SELECT 1 FROM unnest(CAST(:languages AS text[])) AS lang(term)
                                WHERE strpos(lower(fl.label), lang.term) > 0
                            )
                      ))
                      AND (cardinality(CAST(:countries AS text[])) = 0 OR EXISTS (
                          SELECT 1 FROM movie_features fc
                          WHERE fc.movie_id = m.id AND fc.feature_type = 'COUNTRY'
                            AND EXISTS (
                                SELECT 1 FROM unnest(CAST(:countries AS text[])) AS country(term)
                                WHERE strpos(lower(fc.label), country.term) > 0
                            )
                      ))
                )
                SELECT id, wikidata_qid, title, original_title, year, runtime_minutes
                FROM matched
                ORDER BY title_suggested DESC, keyword_hits DESC, quality_score DESC, id ASC
                LIMIT :limit
                """)
                .param("owner", owner)
                .param("mediaTypes", types)
                .param("maxRuntime", maxRuntimeMinutes, Types.INTEGER)
                .param("minYear", minYear, Types.INTEGER)
                .param("maxYear", maxYear, Types.INTEGER)
                .param("languages", normalizedLanguages)
                .param("countries", normalizedCountries)
                .param("keywords", normalizedKeywords)
                .param("suggestedTitles", normalizedTitles)
                .param("limit", limit)
                .query(this::readFilm)
                .list();
        return summaries(films);
    }

    public List<FilmSummary> jointMatchCandidates(long userA, long userB, Integer maxRuntimeMinutes,
                                                  Integer minYear, Integer maxYear,
                                                  List<String> languages, List<String> countries,
                                                  List<String> keywords, List<String> suggestedTitles, int limit) {
        return jointMatchCandidates(userA, userB, maxRuntimeMinutes, minYear, maxYear,
                languages, countries, keywords, suggestedTitles, "MOVIE", limit);
    }

    public List<FilmSummary> jointMatchCandidates(long userA, long userB, Integer maxRuntimeMinutes,
                                                  Integer minYear, Integer maxYear,
                                                  List<String> languages, List<String> countries,
                                                  List<String> keywords, List<String> suggestedTitles,
                                                  String mediaScope, int limit) {
        String[] types = mediaTypesForScope(mediaScope);
        String[] normalizedLanguages = normalizeTerms(languages, 3);
        String[] normalizedCountries = normalizeTerms(countries, 10);
        String[] normalizedKeywords = normalizeTerms(keywords, 5);
        String[] normalizedTitles = normalizeTerms(suggestedTitles, 20);
        var films = jdbc.sql("""
                WITH kw AS (
                    SELECT unnest(CAST(:keywords AS text[])) AS term
                ), dir_a AS (
                    SELECT md.director_id, (AVG(r.half_stars) - 6.0) / 10.0 AS boost
                    FROM movie_ratings r
                    JOIN movie_directors md ON md.movie_id = r.movie_id
                    WHERE r.user_id = :userA
                    GROUP BY md.director_id
                ), dir_b AS (
                    SELECT md.director_id, (AVG(r.half_stars) - 6.0) / 10.0 AS boost
                    FROM movie_ratings r
                    JOIN movie_directors md ON md.movie_id = r.movie_id
                    WHERE r.user_id = :userB
                    GROUP BY md.director_id
                ), wl_a AS (
                    SELECT DISTINCT md.director_id
                    FROM user_movies um
                    JOIN movie_directors md ON md.movie_id = um.movie_id
                    WHERE um.user_id = :userA AND um.status = 'WATCHLIST'
                ), wl_b AS (
                    SELECT DISTINCT md.director_id
                    FROM user_movies um
                    JOIN movie_directors md ON md.movie_id = um.movie_id
                    WHERE um.user_id = :userB AND um.status = 'WATCHLIST'
                ), feat_a AS (
                    SELECT f.feature_type, f.label, (AVG(r.half_stars) - 6.0) / 16.0 AS boost
                    FROM movie_ratings r
                    JOIN movie_features f ON f.movie_id = r.movie_id
                    WHERE r.user_id = :userA
                    GROUP BY f.feature_type, f.label
                ), feat_b AS (
                    SELECT f.feature_type, f.label, (AVG(r.half_stars) - 6.0) / 16.0 AS boost
                    FROM movie_ratings r
                    JOIN movie_features f ON f.movie_id = r.movie_id
                    WHERE r.user_id = :userB
                    GROUP BY f.feature_type, f.label
                ), m_dir_a AS (
                    SELECT md.movie_id, MAX(da.boost) AS boost
                    FROM movie_directors md
                    JOIN dir_a da ON da.director_id = md.director_id
                    GROUP BY md.movie_id
                ), m_dir_b AS (
                    SELECT md.movie_id, MAX(db.boost) AS boost
                    FROM movie_directors md
                    JOIN dir_b db ON db.director_id = md.director_id
                    GROUP BY md.movie_id
                ), m_wl_a AS (
                    SELECT DISTINCT md.movie_id
                    FROM movie_directors md
                    JOIN wl_a w ON w.director_id = md.director_id
                ), m_wl_b AS (
                    SELECT DISTINCT md.movie_id
                    FROM movie_directors md
                    JOIN wl_b w ON w.director_id = md.director_id
                ), m_feat_a AS (
                    SELECT mf.movie_id, AVG(fa.boost) AS boost
                    FROM movie_features mf
                    JOIN feat_a fa ON fa.feature_type = mf.feature_type AND fa.label = mf.label
                    GROUP BY mf.movie_id
                ), m_feat_b AS (
                    SELECT mf.movie_id, AVG(fb.boost) AS boost
                    FROM movie_features mf
                    JOIN feat_b fb ON fb.feature_type = mf.feature_type AND fb.label = mf.label
                    GROUP BY mf.movie_id
                ), scored AS (
                    SELECT m.id, m.wikidata_qid, m.title, m.original_title, m.year, m.runtime_minutes,
                           (cardinality(CAST(:suggestedTitles AS text[])) > 0 AND (
                               lower(m.title) = ANY(CAST(:suggestedTitles AS text[]))
                               OR lower(coalesce(m.original_title, '')) = ANY(CAST(:suggestedTitles AS text[]))
                               OR EXISTS (
                                   SELECT 1 FROM movie_title_variants vt
                                   WHERE vt.movie_id = m.id AND lower(vt.title) = ANY(CAST(:suggestedTitles AS text[]))
                               )
                           )) AS title_suggested,
                           CASE WHEN cardinality(CAST(:keywords AS text[])) = 0 THEN 0
                           ELSE (SELECT count(DISTINCT kw.term) FROM kw
                               WHERE strpos(lower(m.title), kw.term) > 0
                                  OR strpos(lower(coalesce(m.original_title, '')), kw.term) > 0
                                  OR EXISTS (SELECT 1 FROM movie_features f WHERE f.movie_id = m.id AND strpos(lower(f.label), kw.term) > 0)
                                  OR EXISTS (SELECT 1 FROM movie_directors md JOIN directors d ON d.id = md.director_id
                                             WHERE md.movie_id = m.id AND strpos(lower(d.display_name), kw.term) > 0)
                                  OR EXISTS (SELECT 1 FROM movie_title_variants v WHERE v.movie_id = m.id AND strpos(lower(v.title), kw.term) > 0)
                           ) END AS keyword_hits,
                           (0.50
                            + COALESCE(mda.boost, 0.0)
                            + CASE WHEN mwla.movie_id IS NOT NULL THEN 0.12 ELSE 0.0 END
                            + COALESCE(mfa.boost, 0.0)
                            + CASE WHEN imdb.movie_id IS NOT NULL
                                   THEN (((imdb.num_votes * imdb.average_rating + 5000.0 * 7.0) / (imdb.num_votes + 5000.0)) - 6.0) / 12.0
                                   ELSE 0.04 END
                           ) AS score_a,
                           (0.50
                            + COALESCE(mdb.boost, 0.0)
                            + CASE WHEN mwlb.movie_id IS NOT NULL THEN 0.12 ELSE 0.0 END
                            + COALESCE(mfb.boost, 0.0)
                            + CASE WHEN imdb.movie_id IS NOT NULL
                                   THEN (((imdb.num_votes * imdb.average_rating + 5000.0 * 7.0) / (imdb.num_votes + 5000.0)) - 6.0) / 12.0
                                   ELSE 0.04 END
                           ) AS score_b
                    FROM movies m
                    LEFT JOIN user_movies va ON va.user_id = :userA AND va.movie_id = m.id
                    LEFT JOIN user_movies vb ON vb.user_id = :userB AND vb.movie_id = m.id
                    LEFT JOIN movie_imdb_ratings imdb ON imdb.movie_id = m.id
                    LEFT JOIN m_dir_a mda ON mda.movie_id = m.id
                    LEFT JOIN m_dir_b mdb ON mdb.movie_id = m.id
                    LEFT JOIN m_wl_a mwla ON mwla.movie_id = m.id
                    LEFT JOIN m_wl_b mwlb ON mwlb.movie_id = m.id
                    LEFT JOIN m_feat_a mfa ON mfa.movie_id = m.id
                    LEFT JOIN m_feat_b mfb ON mfb.movie_id = m.id
                    WHERE (va.status IS NULL OR va.status = 'WATCHLIST')
                      AND (vb.status IS NULL OR vb.status = 'WATCHLIST')
                      AND m.media_type = ANY(:mediaTypes)
                      AND (:maxRuntime IS NULL OR m.runtime_minutes <= :maxRuntime)
                      AND (:minYear IS NULL OR m.year >= :minYear)
                      AND (:maxYear IS NULL OR m.year <= :maxYear)
                      AND (cardinality(CAST(:languages AS text[])) = 0 OR EXISTS (
                          SELECT 1 FROM movie_features fl
                          WHERE fl.movie_id = m.id AND fl.feature_type = 'LANGUAGE'
                            AND EXISTS (SELECT 1 FROM unnest(CAST(:languages AS text[])) AS lang(term) WHERE strpos(lower(fl.label), lang.term) > 0)
                      ))
                      AND (cardinality(CAST(:countries AS text[])) = 0 OR EXISTS (
                          SELECT 1 FROM movie_features fc
                          WHERE fc.movie_id = m.id AND fc.feature_type = 'COUNTRY'
                            AND EXISTS (SELECT 1 FROM unnest(CAST(:countries AS text[])) AS country(term) WHERE strpos(lower(fc.label), country.term) > 0)
                      ))
                )
                SELECT id, wikidata_qid, title, original_title, year, runtime_minutes
                FROM scored
                ORDER BY title_suggested DESC,
                         keyword_hits DESC,
                         (0.5 * ((score_a + score_b) / 2.0) + 0.5 * LEAST(score_a, score_b)) DESC,
                         id ASC
                LIMIT :limit
                """)
                .param("userA", userA)
                .param("userB", userB)
                .param("mediaTypes", types)
                .param("maxRuntime", maxRuntimeMinutes, Types.INTEGER)
                .param("minYear", minYear, Types.INTEGER)
                .param("maxYear", maxYear, Types.INTEGER)
                .param("languages", normalizedLanguages)
                .param("countries", normalizedCountries)
                .param("keywords", normalizedKeywords)
                .param("suggestedTitles", normalizedTitles)
                .param("limit", limit)
                .query(this::readFilm)
                .list();
        return summaries(films);
    }

    public AggregateTasteHints memberAggregateTasteHints(long owner) {
        int signalCount = jdbc.sql("""
                SELECT (SELECT count(*) FROM movie_ratings WHERE user_id = :owner)
                     + (SELECT count(*) FROM user_movies WHERE user_id = :owner AND status = 'WATCHLIST')
                """)
                .param("owner", owner).query(Integer.class).single();
        List<String> topFeatures = jdbc.sql("""
                SELECT f.label
                FROM movie_ratings r
                JOIN movie_features f ON f.movie_id = r.movie_id
                WHERE r.user_id = :owner AND r.half_stars >= 7
                  AND f.feature_type IN ('GENRE', 'COUNTRY')
                GROUP BY f.label
                ORDER BY COUNT(*) DESC, AVG(r.half_stars) DESC, f.label ASC
                LIMIT 5
                """)
                .param("owner", owner).query(String.class).list();
        List<String> topDirectors = jdbc.sql("""
                SELECT d.display_name
                FROM movie_ratings r
                JOIN movie_directors md ON md.movie_id = r.movie_id
                JOIN directors d ON d.id = md.director_id
                WHERE r.user_id = :owner AND r.half_stars >= 7
                GROUP BY d.id, d.display_name
                ORDER BY AVG(r.half_stars) DESC, COUNT(*) DESC, lower(d.display_name) ASC
                LIMIT 3
                """)
                .param("owner", owner).query(String.class).list();
        return new AggregateTasteHints(signalCount, topFeatures, topDirectors);
    }

    private static String[] normalizeTerms(List<String> terms, int max) {
        if (terms == null) return new String[0];
        return terms.stream()
                .filter(term -> term != null && !term.isBlank())
                .map(term -> term.strip().toLowerCase())
                .distinct()
                .limit(max)
                .toArray(String[]::new);
    }

    private Optional<Director> directorById(long id) {
        return jdbc.sql("""
                SELECT d.id, d.wikidata_qid, d.display_name, p.profile_path
                FROM directors d
                LEFT JOIN director_portraits p ON p.director_id = d.id
                WHERE d.id = :id
                """)
                .param("id", id)
                .query((result, row) -> {
                    String profilePath = result.getString("profile_path");
                    String portraitUrl = profilePath == null ? null : "https://image.tmdb.org/t/p/w342" + profilePath;
                    return new Director(result.getLong("id"), result.getString("display_name"),
                            result.getString("wikidata_qid"), portraitUrl);
                }).optional();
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
        Map<Long, ImdbRating> ratings = jdbc.sql("""
                SELECT movie_id, average_rating, num_votes
                FROM movie_imdb_ratings
                WHERE movie_id IN (:ids)
                """)
                .param("ids", ids)
                .query((result, row) -> new FilmImdbRating(result.getLong("movie_id"),
                        new ImdbRating(result.getBigDecimal("average_rating"), result.getInt("num_votes"))))
                .list().stream().collect(Collectors.toMap(FilmImdbRating::movieId, FilmImdbRating::rating));
        Map<Long, String> posters = jdbc.sql("""
                SELECT movie_id, poster_path
                FROM movie_posters
                WHERE movie_id IN (:ids)
                """)
                .param("ids", ids)
                .query((result, row) -> Map.entry(result.getLong("movie_id"),
                        "https://image.tmdb.org/t/p/w342" + result.getString("poster_path")))
                .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Map<Long, String> mediaTypes = jdbc.sql("""
                SELECT id, media_type
                FROM movies
                WHERE id IN (:ids)
                """)
                .param("ids", ids)
                .query((result, row) -> Map.entry(result.getLong("id"), result.getString("media_type")))
                .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Map<Long, Integer> totalSeasons = jdbc.sql("""
                SELECT movie_id, season_count
                FROM series_details
                WHERE movie_id IN (:ids) AND season_count > 0
                """)
                .param("ids", ids)
                .query((result, row) -> Map.entry(result.getLong("movie_id"), result.getInt("season_count")))
                .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Map<Long, String> localized = localizedTitles(ids);
        return films.stream().map(film -> {
            ImdbRating rating = ratings.get(film.id());
            String displayTitle = localized.getOrDefault(film.id(), film.title());
            return new FilmSummary(film.id(), film.wikidataQid(), displayTitle, film.originalTitle(), film.year(),
                    film.runtimeMinutes(), links.getOrDefault(film.id(), List.of()),
                    rating == null ? null : rating.averageRating(),
                    rating == null ? null : rating.numVotes(),
                    posters.get(film.id()),
                    mediaTypes.getOrDefault(film.id(), "MOVIE"),
                    totalSeasons.get(film.id()));
        }).toList();
    }

    public Map<Long, String> localizedTitles(List<Long> movieIds) {
        if (movieIds == null || movieIds.isEmpty()) {
            return Map.of();
        }
        String locale = RequestLocaleContext.current();
        List<String> priority;
        if ("zh-CN".equals(locale)) {
            priority = List.of("zh-hans", "zh-cn", "zh", "zh-hant", "zh-tw", "zh-hk");
        } else if ("es-MX".equals(locale)) {
            priority = List.of("es-419", "es-mx", "es");
        } else {
            return Map.of();
        }
        var rows = jdbc.sql("""
                SELECT movie_id, lower(language_tag) AS tag, title
                FROM movie_title_variants
                WHERE movie_id IN (:ids)
                  AND lower(language_tag) IN (:tags)
                """)
                .param("ids", movieIds)
                .param("tags", priority)
                .query((rs, row) -> new TitleVariantRow(rs.getLong("movie_id"), rs.getString("tag"), rs.getString("title")))
                .list();
        Map<Long, Integer> bestRank = new java.util.HashMap<>();
        Map<Long, String> chosen = new java.util.HashMap<>();
        for (TitleVariantRow row : rows) {
            int rank = priority.indexOf(row.tag());
            if (rank < 0) continue;
            Integer existing = bestRank.get(row.movieId());
            if (existing == null || rank < existing) {
                bestRank.put(row.movieId(), rank);
                chosen.put(row.movieId(), row.title());
            }
        }
        return chosen;
    }

    private record TitleVariantRow(long movieId, String tag, String title) {}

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
    private record Director(long id, String name, String wikidataQid, String portraitUrl) {}
    private record FilmDirector(long movieId, DirectorLink director) {}
    private record ImdbRating(BigDecimal averageRating, int numVotes) {}
    private record FilmImdbRating(long movieId, ImdbRating rating) {}
    private record MemberFilm(Film film, String status) {}
    private record RecommendationCandidate(Film film, DirectorEvidence evidence, Long watchlistDirectorId,
                                           FeatureEvidence featureEvidence, QualityPriorEvidence qualityPrior) {}

    public record DirectorLink(long id, String name) {}
    public record FilmSummary(long id, String wikidataQid, String title, String originalTitle, Integer year, Integer runtimeMinutes,
                              List<DirectorLink> directors, BigDecimal imdbRating, Integer imdbVotes, String posterUrl,
                              String mediaType, Integer totalSeasons) {
        public FilmSummary(long id, String wikidataQid, String title, String originalTitle, Integer year, Integer runtimeMinutes,
                           List<DirectorLink> directors, BigDecimal imdbRating, Integer imdbVotes, String posterUrl) {
            this(id, wikidataQid, title, originalTitle, year, runtimeMinutes, directors, imdbRating, imdbVotes, posterUrl, "MOVIE", null);
        }
    }
    public record TasteSignal(long movieId, String title, Integer year, String directors, String status, Integer halfStars) {}
    public record AggregateTasteHints(int signalCount, List<String> topFeatures, List<String> topDirectors) {}
    public record CatalogPage(List<FilmSummary> items, int page, int size, boolean hasMore,
                              long totalItems, long totalPages) {}
    record DirectorEvidence(long directorId, long ratedFilmCount) {}
    record FeatureEvidence(String featureType, String label, long matchedFilmCount) {}
    record QualityPriorEvidence(BigDecimal averageRating, int numVotes) {}
    public record RecommendationPage(List<FilmSummary> items, int page, int size, boolean hasMore,
                                     long totalItems, long totalPages, Integer maxRuntimeMinutes,
                                     Map<Long, DirectorEvidence> directorEvidence,
                                     Map<Long, Long> watchlistEvidence,
                                     Map<Long, FeatureEvidence> featureEvidence,
                                     Map<Long, QualityPriorEvidence> qualityPriorEvidence) {}
    record FilmDetails(FilmSummary movie, List<Source> sources, List<String> genres, List<String> countries) {}
    record DirectorDetails(Director director, List<Source> sources, CatalogPage collectedFilms) {}
    public record MemberDirectorDetails(Director director, List<Source> sources, CatalogPage collectedFilms,
                                        Map<Long, String> viewingStatuses) {}
    record Source(String provider, String itemId, String url, String rightsHolder, String license,
                  String licenseUrl, OffsetDateTime retrievedAt) {}
}
