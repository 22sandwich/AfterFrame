package com.afterframe.backend.identity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class SeriesProgressController {
    private final JdbcClient jdbc;

    SeriesProgressController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/movies/{movieId}/series")
    ResponseEntity<SeriesOverview> seriesInfo(@PathVariable long movieId) {
        if (movieId < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid ID.");
        }
        SeriesHeader header = jdbc.sql("""
                SELECT m.media_type, sd.end_year, sd.series_status,
                       coalesce(sd.season_count, 0) AS season_count,
                       coalesce(sd.episode_count, 0) AS episode_count
                FROM movies m
                LEFT JOIN series_details sd ON sd.movie_id = m.id
                WHERE m.id = :id
                """)
                .param("id", movieId)
                .query((rs, idx) -> new SeriesHeader(
                        rs.getString("media_type"),
                        rs.getObject("end_year", Integer.class),
                        rs.getString("series_status"),
                        rs.getInt("season_count"),
                        rs.getInt("episode_count")))
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Title not found."));

        List<SeasonInfo> seasons = jdbc.sql("""
                SELECT id, season_number, title, air_year, episode_count, poster_path
                FROM series_seasons
                WHERE movie_id = :id
                ORDER BY season_number ASC
                """)
                .param("id", movieId)
                .query((rs, idx) -> {
                    String path = rs.getString("poster_path");
                    return new SeasonInfo(
                            rs.getLong("id"),
                            rs.getInt("season_number"),
                            rs.getString("title"),
                            rs.getObject("air_year", Integer.class),
                            rs.getInt("episode_count"),
                            path == null ? null : "https://image.tmdb.org/t/p/w185" + path);
                })
                .list();

        return ResponseEntity.ok(new SeriesOverview(
                header.mediaType(),
                header.endYear(),
                header.seriesStatus(),
                header.seasonCount() > 0 ? header.seasonCount() : seasons.size(),
                header.episodeCount(),
                seasons));
    }

    @GetMapping("/api/me/movies/{movieId}/series-progress")
    ResponseEntity<MemberSeriesProgress> getProgress(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                                     @PathVariable long movieId) {
        if (movieId < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid ID.");
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loadProgress(member.id(), movieId));
    }

    @PutMapping("/api/me/movies/{movieId}/series-progress")
    @Transactional
    ResponseEntity<MemberSeriesProgress> updateProgress(
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
            @PathVariable long movieId,
            @RequestBody(required = false) ProgressUpdateInput input) {
        if (movieId < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid ID.");
        }
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM movies WHERE id = :id)")
                .param("id", movieId).query(Boolean.class).single();
        if (!exists) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Title not found.");
        }

        long me = member.id();
        ProgressPoint current = jdbc.sql("""
                SELECT current_season, current_episode
                FROM user_series_progress
                WHERE user_id = :me AND movie_id = :id
                """)
                .param("me", me)
                .param("id", movieId)
                .query((rs, idx) -> new ProgressPoint(rs.getInt("current_season"), rs.getInt("current_episode")))
                .optional()
                .orElse(new ProgressPoint(1, 0));

        int nextSeason = input != null && input.currentSeason() != null
                ? Math.max(0, Math.min(200, input.currentSeason()))
                : current.season();
        int nextEpisode = input != null && input.currentEpisode() != null
                ? Math.max(0, Math.min(5000, input.currentEpisode()))
                : current.episode();

        if (input != null && Boolean.TRUE.equals(input.incrementEpisode())) {
            List<SeasonBounds> seasons = jdbc.sql("""
                    SELECT season_number, episode_count
                    FROM series_seasons
                    WHERE movie_id = :id AND season_number >= 1
                    ORDER BY season_number ASC
                    """)
                    .param("id", movieId)
                    .query((rs, idx) -> new SeasonBounds(rs.getInt("season_number"), rs.getInt("episode_count")))
                    .list();

            nextEpisode = current.episode() + 1;
            nextSeason = current.season();
            for (int i = 0; i < seasons.size(); i++) {
                SeasonBounds sb = seasons.get(i);
                if (sb.seasonNumber() == current.season() && sb.episodeCount() > 0 && nextEpisode > sb.episodeCount()) {
                    if (i + 1 < seasons.size()) {
                        nextSeason = seasons.get(i + 1).seasonNumber();
                        nextEpisode = 1;
                    } else {
                        nextEpisode = sb.episodeCount();
                    }
                    break;
                }
            }
        }

        jdbc.sql("""
                INSERT INTO user_series_progress (user_id, movie_id, current_season, current_episode, updated_at)
                VALUES (:me, :id, :season, :episode, statement_timestamp())
                ON CONFLICT (user_id, movie_id) DO UPDATE
                SET current_season = EXCLUDED.current_season,
                    current_episode = EXCLUDED.current_episode,
                    updated_at = statement_timestamp()
                """)
                .param("me", me)
                .param("id", movieId)
                .param("season", nextSeason)
                .param("episode", nextEpisode)
                .update();

        // Automatically move WATCHLIST or unset entries to WATCHING when tracking episodes.
        String existingStatus = jdbc.sql("SELECT status FROM user_movies WHERE user_id = :me AND movie_id = :id")
                .param("me", me).param("id", movieId).query(String.class).optional().orElse(null);
        if (existingStatus == null || "WATCHLIST".equals(existingStatus)) {
            jdbc.sql("""
                    INSERT INTO user_movies (user_id, movie_id, status, watched_on, updated_at)
                    VALUES (:me, :id, 'WATCHING', NULL, statement_timestamp())
                    ON CONFLICT (user_id, movie_id) DO UPDATE
                    SET status = 'WATCHING', watched_on = NULL, updated_at = statement_timestamp()
                    """)
                    .param("me", me)
                    .param("id", movieId)
                    .update();
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loadProgress(me, movieId));
    }

    @PutMapping("/api/me/seasons/{seasonId}")
    @Transactional
    ResponseEntity<SeasonRecord> saveSeasonRecord(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                                  @PathVariable long seasonId,
                                                  @RequestBody SeasonRecordInput input) {
        if (seasonId < 1 || input == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid season record.");
        }
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM series_seasons WHERE id = :id)")
                .param("id", seasonId).query(Boolean.class).single();
        if (!exists) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Season not found.");
        }

        Integer halfStars = null;
        if (input.rating() != null) {
            BigDecimal doubled = input.rating().multiply(BigDecimal.valueOf(2));
            if (doubled.stripTrailingZeros().scale() > 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ratings must be in half-star steps (0.5 to 5.0).");
            }
            int hs = doubled.intValueExact();
            if (hs < 1 || hs > 10) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ratings must be between 0.5 and 5.0.");
            }
            halfStars = hs;
        }
        boolean watched = Boolean.TRUE.equals(input.watched()) || halfStars != null;

        jdbc.sql("""
                INSERT INTO user_season_records (user_id, season_id, watched, half_stars, updated_at)
                VALUES (:me, :seasonId, :watched, :halfStars, statement_timestamp())
                ON CONFLICT (user_id, season_id) DO UPDATE
                SET watched = EXCLUDED.watched,
                    half_stars = EXCLUDED.half_stars,
                    updated_at = statement_timestamp()
                """)
                .param("me", member.id())
                .param("seasonId", seasonId)
                .param("watched", watched)
                .param("halfStars", halfStars, Types.SMALLINT)
                .update();

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new SeasonRecord(seasonId, watched, toStars(halfStars)));
    }

    @DeleteMapping("/api/me/seasons/{seasonId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteSeasonRecord(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                            @PathVariable long seasonId) {
        jdbc.sql("DELETE FROM user_season_records WHERE user_id = :me AND season_id = :seasonId")
                .param("me", member.id())
                .param("seasonId", seasonId)
                .update();
    }

    private MemberSeriesProgress loadProgress(long me, long movieId) {
        ProgressPoint point = jdbc.sql("""
                SELECT current_season, current_episode
                FROM user_series_progress
                WHERE user_id = :me AND movie_id = :id
                """)
                .param("me", me)
                .param("id", movieId)
                .query((rs, idx) -> new ProgressPoint(rs.getInt("current_season"), rs.getInt("current_episode")))
                .optional()
                .orElse(null);

        Map<Long, SeasonRecord> seasonRecords = jdbc.sql("""
                SELECT r.season_id, r.watched, r.half_stars
                FROM user_season_records r
                JOIN series_seasons s ON s.id = r.season_id
                WHERE r.user_id = :me AND s.movie_id = :id
                """)
                .param("me", me)
                .param("id", movieId)
                .query((rs, idx) -> new SeasonRecord(
                        rs.getLong("season_id"),
                        rs.getBoolean("watched"),
                        toStars(rs.getObject("half_stars", Integer.class))))
                .list()
                .stream()
                .collect(Collectors.toMap(SeasonRecord::seasonId, r -> r));

        return new MemberSeriesProgress(
                point == null ? null : point.season(),
                point == null ? null : point.episode(),
                seasonRecords);
    }

    private static BigDecimal toStars(Integer halfStars) {
        if (halfStars == null) return null;
        return BigDecimal.valueOf(halfStars).divide(BigDecimal.valueOf(2), 1, RoundingMode.HALF_UP);
    }

    private record SeriesHeader(String mediaType, Integer endYear, String seriesStatus, int seasonCount, int episodeCount) {}
    private record ProgressPoint(int season, int episode) {}
    private record SeasonBounds(int seasonNumber, int episodeCount) {}

    record SeasonInfo(long id, int seasonNumber, String title, Integer airYear, int episodeCount, String posterUrl) {}
    record SeriesOverview(String mediaType, Integer endYear, String seriesStatus,
                          int seasonCount, int episodeCount, List<SeasonInfo> seasons) {}

    record ProgressUpdateInput(Integer currentSeason, Integer currentEpisode, Boolean incrementEpisode) {}
    record SeasonRecordInput(Boolean watched, BigDecimal rating) {}
    record SeasonRecord(long seasonId, boolean watched, BigDecimal rating) {}
    record MemberSeriesProgress(Integer currentSeason, Integer currentEpisode, Map<Long, SeasonRecord> seasonRecords) {}
}
