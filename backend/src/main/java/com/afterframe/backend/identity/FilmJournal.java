package com.afterframe.backend.identity;

import java.math.BigDecimal;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@Profile("local-db & !wikidata-import")
class FilmJournal {
    private final JdbcClient jdbc;

    FilmJournal(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Entry> get(long owner, long movieId) {
        return jdbc.sql("""
                SELECT r.half_stars, n.body
                FROM movies m
                LEFT JOIN movie_ratings r ON r.movie_id = m.id AND r.user_id = :owner
                LEFT JOIN reviews n ON n.movie_id = m.id AND n.user_id = :owner
                WHERE m.id = :movie AND (r.movie_id IS NOT NULL OR n.movie_id IS NOT NULL)
                """).param("owner", owner).param("movie", movieId)
                .query((row, index) -> {
                    Integer halfStars = row.getObject("half_stars", Integer.class);
                    return new Entry(halfStars == null ? null : BigDecimal.valueOf(halfStars * 5L, 1),
                            row.getString("body"));
                }).optional();
    }

    boolean saveRating(long owner, long movieId, int halfStars) {
        return jdbc.sql("""
                INSERT INTO movie_ratings (user_id, movie_id, half_stars)
                SELECT :owner, id, :rating FROM movies WHERE id = :movie
                ON CONFLICT (user_id, movie_id) DO UPDATE SET half_stars = EXCLUDED.half_stars
                """).param("owner", owner).param("movie", movieId).param("rating", halfStars).update() == 1;
    }

    void clearRating(long owner, long movieId) {
        jdbc.sql("DELETE FROM movie_ratings WHERE user_id = :owner AND movie_id = :movie")
                .param("owner", owner).param("movie", movieId).update();
    }

    boolean saveNote(long owner, long movieId, String note) {
        return jdbc.sql("""
                INSERT INTO reviews (user_id, movie_id, body)
                SELECT :owner, id, :note FROM movies WHERE id = :movie
                ON CONFLICT (user_id, movie_id) DO UPDATE SET body = EXCLUDED.body
                """).param("owner", owner).param("movie", movieId).param("note", note).update() == 1;
    }

    void clearNote(long owner, long movieId) {
        jdbc.sql("DELETE FROM reviews WHERE user_id = :owner AND movie_id = :movie")
                .param("owner", owner).param("movie", movieId).update();
    }

    record Entry(BigDecimal rating, String note) {}
}
