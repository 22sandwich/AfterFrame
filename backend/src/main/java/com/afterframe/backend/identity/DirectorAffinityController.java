package com.afterframe.backend.identity;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/me/director-affinity")
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class DirectorAffinityController {
    static final int QUALIFIED_THRESHOLD = 3;
    private final JdbcClient jdbc;

    DirectorAffinityController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    ResponseEntity<AffinityView> ranking(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member) {
        List<DirectorEntry> items = queryEntries(jdbc, member.id());
        Preferences preferences = readPreferences(member.id());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new AffinityView(items, preferences, QUALIFIED_THRESHOLD));
    }

    static List<DirectorEntry> queryEntries(JdbcClient jdbc, long owner) {
        return jdbc.sql("""
                SELECT d.id,
                       d.display_name,
                       p.profile_path,
                       ROUND(AVG(r.half_stars) / 2.0, 2) AS average_rating,
                       COUNT(DISTINCT r.movie_id) AS rated_film_count
                FROM movie_ratings r
                JOIN movie_directors md ON md.movie_id = r.movie_id
                JOIN directors d ON d.id = md.director_id
                LEFT JOIN director_portraits p ON p.director_id = d.id
                WHERE r.user_id = :owner
                GROUP BY d.id, d.display_name, p.profile_path
                ORDER BY (COUNT(DISTINCT r.movie_id) >= :threshold) DESC,
                         ROUND(AVG(r.half_stars) / 2.0, 2) DESC,
                         COUNT(DISTINCT r.movie_id) DESC,
                         lower(d.display_name) ASC,
                         d.id ASC
                """)
                .param("owner", owner)
                .param("threshold", QUALIFIED_THRESHOLD)
                .query((row, index) -> {
                    String path = row.getString("profile_path");
                    String portraitUrl = path == null ? null : "https://image.tmdb.org/t/p/w342" + path;
                    int count = row.getInt("rated_film_count");
                    return new DirectorEntry(
                            row.getLong("id"),
                            row.getString("display_name"),
                            portraitUrl,
                            row.getBigDecimal("average_rating"),
                            count,
                            count >= QUALIFIED_THRESHOLD);
                })
                .list();
    }

    @PutMapping("/preferences")
    ResponseEntity<Preferences> updatePreferences(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                                  @RequestBody PreferencesInput input) {
        if (input == null || (input.navVisible() == null && input.shareVisible() == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Specify navVisible or shareVisible to update preferences.");
        }
        Preferences current = readPreferences(member.id());
        boolean navVisible = input.navVisible() != null ? input.navVisible() : current.navVisible();
        boolean shareVisible = input.shareVisible() != null ? input.shareVisible() : current.shareVisible();
        jdbc.sql("""
                UPDATE users
                SET director_ranking_nav_visible = :navVisible,
                    director_ranking_share_visible = :shareVisible
                WHERE id = :owner
                """)
                .param("navVisible", navVisible)
                .param("shareVisible", shareVisible)
                .param("owner", member.id())
                .update();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new Preferences(navVisible, shareVisible));
    }

    private Preferences readPreferences(long owner) {
        return jdbc.sql("""
                SELECT director_ranking_nav_visible, director_ranking_share_visible
                FROM users WHERE id = :owner
                """)
                .param("owner", owner)
                .query((row, index) -> new Preferences(
                        row.getBoolean("director_ranking_nav_visible"),
                        row.getBoolean("director_ranking_share_visible")))
                .single();
    }

    record DirectorEntry(long directorId, String name, String portraitUrl,
                         BigDecimal averageRating, int ratedFilmCount, boolean qualified) {}

    record Preferences(boolean navVisible, boolean shareVisible) {}

    record PreferencesInput(Boolean navVisible, Boolean shareVisible) {}

    record AffinityView(List<DirectorEntry> items, Preferences preferences, int qualifiedThreshold) {}
}
