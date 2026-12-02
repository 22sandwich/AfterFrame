package com.afterframe.backend.identity;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@Profile("local-db & !wikidata-import")
class ViewingRecords {
    private static final int PAGE_SIZE = 25;
    private final JdbcClient jdbc;

    ViewingRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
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

    RecordPage list(long owner, Status status, int page) {
        var items = jdbc.sql("""
                SELECT r.movie_id, r.status, r.watched_on, m.title, m.year
                FROM user_movies r JOIN movies m ON m.id = r.movie_id
                WHERE r.user_id = :owner AND (:status IS NULL OR r.status = :status)
                ORDER BY r.updated_at DESC, r.movie_id DESC
                LIMIT :limit OFFSET :offset
                """).param("owner", owner).param("status", status == null ? null : status.name(), Types.VARCHAR)
                .param("limit", PAGE_SIZE + 1).param("offset", (long) page * PAGE_SIZE)
                .query((row, index) -> new ListedFilm(record(row), row.getString("title"),
                        row.getObject("year", Integer.class))).list();
        boolean hasMore = items.size() > PAGE_SIZE;
        return new RecordPage(hasMore ? items.subList(0, PAGE_SIZE) : items, page, hasMore);
    }

    private ViewingRecord record(ResultSet row) throws SQLException {
        return new ViewingRecord(row.getLong("movie_id"), Status.valueOf(row.getString("status")),
                row.getObject("watched_on", LocalDate.class));
    }

    enum Status { WATCHED, WATCHLIST }
    record ViewingRecord(long movieId, Status status, LocalDate watchedOn) {}
    record ListedFilm(ViewingRecord record, String title, Integer year) {}
    record RecordPage(List<ListedFilm> items, int page, boolean hasMore) {}
}
