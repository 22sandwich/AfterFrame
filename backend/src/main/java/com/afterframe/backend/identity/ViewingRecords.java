package com.afterframe.backend.identity;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.afterframe.backend.catalog.CatalogQueries;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("local-db & !wikidata-import")
class ViewingRecords {
    private static final int PAGE_SIZE = 25;
    private static final String SAVED_FILM_FILTER = """
            FROM user_movies r JOIN movies m ON m.id = r.movie_id
            WHERE r.user_id = :owner
              AND (:status IS NULL OR r.status = :status)
              AND m.media_type = ANY(:mediaTypes)
            """;
    private final JdbcClient jdbc;
    private final CatalogQueries catalog;

    ViewingRecords(JdbcClient jdbc, CatalogQueries catalog) {
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    Optional<ViewingRecord> get(long owner, long movieId) {
        return jdbc.sql("""
                SELECT movie_id, status, watched_on FROM user_movies WHERE user_id = :owner AND movie_id = :movie
                """).param("owner", owner).param("movie", movieId)
                .query((row, index) -> record(row)).optional();
    }

    Optional<ViewingRecord> save(long owner, long movieId, Status status, LocalDate watchedOn) {
        return jdbc.sql("""
                INSERT INTO user_movies (user_id, movie_id, status, watched_on)
                SELECT :owner, id, :status, :watchedOn FROM movies WHERE id = :movie
                ON CONFLICT (user_id, movie_id) DO UPDATE
                SET status = EXCLUDED.status, watched_on = EXCLUDED.watched_on, updated_at = statement_timestamp()
                RETURNING movie_id, status, watched_on
                """).param("owner", owner).param("movie", movieId)
                .param("status", status.name()).param("watchedOn", watchedOn, Types.DATE)
                .query((row, index) -> record(row)).optional();
    }

    void remove(long owner, long movieId) {
        jdbc.sql("DELETE FROM user_movies WHERE user_id = :owner AND movie_id = :movie")
                .param("owner", owner).param("movie", movieId).update();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    RecordPage list(long owner, Status status, int page) {
        return list(owner, status, "ALL", page, PAGE_SIZE);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    RecordPage list(long owner, Status status, String mediaType, int page) {
        return list(owner, status, mediaType, page, PAGE_SIZE);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    RecordPage list(long owner, Status status, String mediaType, int page, int pageSize) {
        String filterStatus = status == null ? null : status.name();
        String[] types = CatalogQueries.mediaTypesForScope(mediaType == null || mediaType.isBlank() ? "ALL" : mediaType);
        long totalItems = jdbc.sql("SELECT count(*) " + SAVED_FILM_FILTER)
                .param("owner", owner).param("status", filterStatus, Types.VARCHAR)
                .param("mediaTypes", types)
                .query(Long.class).single();
        var rawItems = jdbc.sql("""
                SELECT r.movie_id, r.status, r.watched_on, m.title, m.year, m.media_type,
                       p.poster_path,
                       mr.half_stars,
                       imdb.average_rating AS imdb_rating, imdb.num_votes AS imdb_votes,
                       sp.current_season, sp.current_episode
                FROM user_movies r
                JOIN movies m ON m.id = r.movie_id
                LEFT JOIN movie_posters p ON p.movie_id = m.id
                LEFT JOIN movie_ratings mr ON mr.user_id = r.user_id AND mr.movie_id = r.movie_id
                LEFT JOIN movie_imdb_ratings imdb ON imdb.movie_id = m.id
                LEFT JOIN user_series_progress sp ON sp.user_id = r.user_id AND sp.movie_id = r.movie_id
                WHERE r.user_id = :owner
                  AND (:status IS NULL OR r.status = :status)
                  AND m.media_type = ANY(:mediaTypes)
                ORDER BY r.updated_at DESC, r.movie_id DESC
                LIMIT :limit OFFSET :offset
                """).param("owner", owner).param("status", filterStatus, Types.VARCHAR)
                .param("mediaTypes", types)
                .param("limit", pageSize).param("offset", (long) page * pageSize)
                .query((row, index) -> {
                    Integer halfStars = row.getObject("half_stars", Integer.class);
                    Double userRating = halfStars == null ? null : halfStars / 2.0;
                    String posterPath = row.getString("poster_path");
                    String posterUrl = posterPath == null ? null : "https://image.tmdb.org/t/p/w342" + posterPath;
                    return new ListedFilm(record(row), row.getString("title"),
                            row.getObject("year", Integer.class),
                            row.getString("media_type"),
                            userRating,
                            row.getBigDecimal("imdb_rating"),
                            row.getObject("imdb_votes", Integer.class),
                            row.getObject("current_season", Integer.class),
                            row.getObject("current_episode", Integer.class),
                            posterUrl);
                }).list();
        var localized = catalog.localizedTitles(rawItems.stream().map(item -> item.record().movieId()).toList());
        var items = localized.isEmpty() ? rawItems : rawItems.stream()
                .map(item -> new ListedFilm(item.record(),
                        localized.getOrDefault(item.record().movieId(), item.title()),
                        item.year(), item.mediaType(), item.userRating(), item.imdbRating(),
                        item.imdbVotes(), item.currentSeason(), item.currentEpisode(), item.posterUrl()))
                .toList();
        long totalPages = Math.ceilDiv(totalItems, pageSize);
        return new RecordPage(items, page, (long) page + 1 < totalPages, totalItems, totalPages);
    }

    private ViewingRecord record(ResultSet row) throws SQLException {
        return new ViewingRecord(row.getLong("movie_id"), Status.valueOf(row.getString("status")),
                row.getObject("watched_on", LocalDate.class));
    }

    @Transactional(readOnly = true)
    java.util.Map<Long, StatusBadge> statusesForMovies(long owner, List<Long> movieIds) {
        if (movieIds == null || movieIds.isEmpty()) {
            return java.util.Map.of();
        }
        var statuses = new java.util.LinkedHashMap<Long, Status>();
        jdbc.sql("""
                SELECT movie_id, status
                FROM user_movies
                WHERE user_id = :owner AND movie_id IN (:ids)
                """)
                .param("owner", owner).param("ids", movieIds)
                .query((row, idx) -> java.util.Map.entry(row.getLong("movie_id"), Status.valueOf(row.getString("status"))))
                .list()
                .forEach(entry -> statuses.put(entry.getKey(), entry.getValue()));
        var ratings = new java.util.LinkedHashMap<Long, Double>();
        jdbc.sql("""
                SELECT movie_id, half_stars
                FROM movie_ratings
                WHERE user_id = :owner AND movie_id IN (:ids)
                """)
                .param("owner", owner).param("ids", movieIds)
                .query((row, idx) -> java.util.Map.entry(row.getLong("movie_id"), row.getInt("half_stars") / 2.0))
                .list()
                .forEach(entry -> ratings.put(entry.getKey(), entry.getValue()));
        var result = new java.util.LinkedHashMap<Long, StatusBadge>();
        var allIds = new java.util.LinkedHashSet<Long>(statuses.keySet());
        allIds.addAll(ratings.keySet());
        for (Long id : allIds) {
            result.put(id, new StatusBadge(statuses.get(id), ratings.get(id)));
        }
        return result;
    }

    enum Status { WATCHED, WATCHLIST, WATCHING, DROPPED }
    record StatusBadge(Status status, Double userRating) {}
    record ViewingRecord(long movieId, Status status, LocalDate watchedOn) {}
    record ListedFilm(ViewingRecord record, String title, Integer year, String mediaType, Double userRating,
                      BigDecimal imdbRating, Integer imdbVotes, Integer currentSeason, Integer currentEpisode,
                      String posterUrl) {}
    record RecordPage(List<ListedFilm> items, int page, boolean hasMore, long totalItems, long totalPages) {}
}
