package com.afterframe.backend.identity;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.afterframe.backend.catalog.CatalogQueries;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class TasteGridController {
    private static final int MAX_GRIDS_PER_OWNER = 20;
    private static final List<String> DEFAULT_CATEGORIES = List.of(
            "favorite", "visuals", "story",
            "moving", "soundtrack", "romantic",
            "rewatch", "hiddenGem", "director");
    private static final Set<String> VALID_CATEGORY_KEYS = Set.copyOf(DEFAULT_CATEGORIES);

    private final JdbcClient jdbc;
    private final CatalogQueries catalog;

    TasteGridController(JdbcClient jdbc, CatalogQueries catalog) {
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    @GetMapping("/api/me/taste-grids")
    ResponseEntity<List<GridSummary>> list(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member) {
        long me = member.id();
        List<GridSummary> grids = jdbc.sql("""
                SELECT g.id, g.title, g.layout, g.updated_at,
                       (SELECT count(*) FROM taste_grid_cells c
                        WHERE c.grid_id = g.id AND c.movie_id IS NOT NULL) AS filled_count
                FROM taste_grids g
                WHERE g.owner_id = :me
                ORDER BY g.updated_at DESC, g.id DESC
                """)
                .param("me", me)
                .query((rs, idx) -> {
                    String layout = rs.getString("layout");
                    return new GridSummary(
                            rs.getLong("id"),
                            rs.getString("title"),
                            layout,
                            rs.getInt("filled_count"),
                            slotCount(layout),
                            rs.getObject("updated_at", OffsetDateTime.class));
                })
                .list();

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(grids);
    }

    @PostMapping("/api/me/taste-grids")
    @Transactional
    ResponseEntity<GridDetail> create(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                      @RequestBody(required = false) CreateGridRequest request) {
        long me = member.id();
        int existing = jdbc.sql("SELECT count(*) FROM taste_grids WHERE owner_id = :me")
                .param("me", me).query(Integer.class).single();
        if (existing >= MAX_GRIDS_PER_OWNER) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "You can save up to " + MAX_GRIDS_PER_OWNER + " taste grids.");
        }

        String title = normalizeTitle(request == null ? null : request.title(), "My Movie Taste Grid");
        String layout = normalizeLayout(request == null ? null : request.layout());

        long gridId = jdbc.sql("""
                INSERT INTO taste_grids (owner_id, title, layout)
                VALUES (:me, :title, :layout)
                RETURNING id
                """)
                .param("me", me)
                .param("title", title)
                .param("layout", layout)
                .query(Long.class)
                .single();

        int slots = slotCount(layout);
        for (int pos = 0; pos < slots; pos++) {
            jdbc.sql("""
                    INSERT INTO taste_grid_cells (grid_id, position, category_key, custom_label, movie_id)
                    VALUES (:gridId, :pos, :catKey, NULL, NULL)
                    """)
                    .param("gridId", gridId)
                    .param("pos", pos)
                    .param("catKey", DEFAULT_CATEGORIES.get(pos))
                    .update();
        }

        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(loadDetail(me, gridId));
    }

    @GetMapping("/api/me/taste-grids/{id}")
    ResponseEntity<GridDetail> get(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                   @PathVariable long id) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loadDetail(member.id(), id));
    }

    @PutMapping("/api/me/taste-grids/{id}")
    @Transactional
    ResponseEntity<GridDetail> update(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                      @PathVariable long id,
                                      @RequestBody UpdateGridRequest request) {
        long me = member.id();
        GridRow row = requireOwner(me, id);
        String nextTitle = request != null && request.title() != null
                ? normalizeTitle(request.title(), row.title()) : row.title();
        String nextLayout = request != null && request.layout() != null
                ? normalizeLayout(request.layout()) : row.layout();
        int slots = slotCount(nextLayout);

        jdbc.sql("""
                UPDATE taste_grids
                SET title = :title, layout = :layout, updated_at = statement_timestamp()
                WHERE id = :id AND owner_id = :me
                """)
                .param("title", nextTitle)
                .param("layout", nextLayout)
                .param("id", id)
                .param("me", me)
                .update();

        if (request != null && request.cells() != null) {
            Set<Long> movieIds = new LinkedHashSet<>();
            Map<Integer, CellInput> byPos = new HashMap<>();
            for (CellInput cell : request.cells()) {
                if (cell == null) continue;
                int pos = cell.position();
                if (pos < 0 || pos >= slots) continue;
                byPos.put(pos, cell);
                if (cell.movieId() != null && cell.movieId() > 0) {
                    movieIds.add(cell.movieId());
                }
            }
            if (!movieIds.isEmpty()) {
                int found = jdbc.sql("SELECT count(*) FROM movies WHERE id IN (:ids)")
                        .param("ids", movieIds)
                        .query(Integer.class)
                        .single();
                if (found != movieIds.size()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "One or more selected films do not exist.");
                }
            }

            jdbc.sql("DELETE FROM taste_grid_cells WHERE grid_id = :id")
                    .param("id", id)
                    .update();

            for (int pos = 0; pos < slots; pos++) {
                CellInput input = byPos.get(pos);
                String catKey = input != null ? normalizeCategoryKey(input.categoryKey()) : DEFAULT_CATEGORIES.get(pos);
                String customLabel = input != null ? normalizeCustomLabel(input.customLabel()) : null;
                Long movieId = (input != null && input.movieId() != null && input.movieId() > 0) ? input.movieId() : null;
                jdbc.sql("""
                        INSERT INTO taste_grid_cells (grid_id, position, category_key, custom_label, movie_id)
                        VALUES (:gridId, :pos, :catKey, :customLabel, :movieId)
                        """)
                        .param("gridId", id)
                        .param("pos", pos)
                        .param("catKey", catKey, Types.VARCHAR)
                        .param("customLabel", customLabel, Types.VARCHAR)
                        .param("movieId", movieId, Types.BIGINT)
                        .update();
            }
        } else if (!nextLayout.equals(row.layout())) {
            // Trim extra positions if shrinking layout, or seed missing positions if expanding.
            jdbc.sql("DELETE FROM taste_grid_cells WHERE grid_id = :id AND position >= :slots")
                    .param("id", id)
                    .param("slots", slots)
                    .update();
            for (int pos = 0; pos < slots; pos++) {
                jdbc.sql("""
                        INSERT INTO taste_grid_cells (grid_id, position, category_key, custom_label, movie_id)
                        VALUES (:gridId, :pos, :catKey, NULL, NULL)
                        ON CONFLICT (grid_id, position) DO NOTHING
                        """)
                        .param("gridId", id)
                        .param("pos", pos)
                        .param("catKey", DEFAULT_CATEGORIES.get(pos))
                        .update();
            }
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loadDetail(me, id));
    }

    @DeleteMapping("/api/me/taste-grids/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void delete(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member, @PathVariable long id) {
        int deleted = jdbc.sql("DELETE FROM taste_grids WHERE id = :id AND owner_id = :me")
                .param("id", id)
                .param("me", member.id())
                .update();
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Taste grid not found.");
        }
    }

    private GridRow requireOwner(long me, long gridId) {
        return jdbc.sql("""
                SELECT id, title, layout, updated_at
                FROM taste_grids
                WHERE id = :id AND owner_id = :me
                """)
                .param("id", gridId)
                .param("me", me)
                .query((rs, idx) -> new GridRow(
                        rs.getLong("id"),
                        rs.getString("title"),
                        rs.getString("layout"),
                        rs.getObject("updated_at", OffsetDateTime.class)))
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Taste grid not found."));
    }

    private GridDetail loadDetail(long me, long gridId) {
        GridRow row = requireOwner(me, gridId);
        int slots = slotCount(row.layout());

        List<RawCell> rawCells = jdbc.sql("""
                SELECT c.position, c.category_key, c.custom_label, c.movie_id,
                       m.title AS movie_title, m.year AS movie_year,
                       p.poster_path,
                       (SELECT d.display_name
                        FROM movie_directors md
                        JOIN directors d ON d.id = md.director_id
                        WHERE md.movie_id = m.id
                        ORDER BY d.id ASC
                        LIMIT 1) AS director_name
                FROM taste_grid_cells c
                LEFT JOIN movies m ON m.id = c.movie_id
                LEFT JOIN movie_posters p ON p.movie_id = m.id
                WHERE c.grid_id = :id AND c.position < :slots
                ORDER BY c.position ASC
                """)
                .param("id", gridId)
                .param("slots", slots)
                .query((rs, idx) -> {
                    Long movieId = rs.getObject("movie_id", Long.class);
                    String posterPath = rs.getString("poster_path");
                    return new RawCell(
                            rs.getInt("position"),
                            rs.getString("category_key"),
                            rs.getString("custom_label"),
                            movieId,
                            rs.getString("movie_title"),
                            rs.getObject("movie_year", Integer.class),
                            posterPath == null ? null : "https://image.tmdb.org/t/p/w342" + posterPath,
                            rs.getString("director_name"));
                })
                .list();

        List<Long> movieIds = rawCells.stream()
                .map(RawCell::movieId)
                .filter(id -> id != null)
                .distinct()
                .toList();
        Map<Long, String> localized = movieIds.isEmpty() ? Map.of() : catalog.localizedTitles(movieIds);

        Map<Integer, GridCell> byPos = new HashMap<>();
        for (RawCell raw : rawCells) {
            GridFilm film = raw.movieId() == null ? null : new GridFilm(
                    raw.movieId(),
                    localized.getOrDefault(raw.movieId(), raw.movieTitle()),
                    raw.movieYear(),
                    raw.posterUrl(),
                    raw.directorName());
            byPos.put(raw.position(), new GridCell(raw.position(), raw.categoryKey(), raw.customLabel(), film));
        }

        List<GridCell> ordered = new ArrayList<>(slots);
        for (int pos = 0; pos < slots; pos++) {
            ordered.add(byPos.getOrDefault(pos, new GridCell(pos, DEFAULT_CATEGORIES.get(pos), null, null)));
        }

        return new GridDetail(row.id(), row.title(), row.layout(), slots, row.updatedAt(), ordered);
    }

    private static int slotCount(String layout) {
        return switch (layout) {
            case "GRID_2X2" -> 4;
            case "GRID_3X2" -> 6;
            default -> 9;
        };
    }

    private static String normalizeLayout(String raw) {
        if ("GRID_2X2".equals(raw) || "GRID_3X2".equals(raw) || "GRID_3X3".equals(raw)) {
            return raw;
        }
        return "GRID_3X3";
    }

    private static String normalizeTitle(String raw, String fallback) {
        String s = raw == null ? "" : raw.strip();
        if (s.isEmpty()) s = fallback;
        if (s.length() > 80) s = s.substring(0, 80).strip();
        return s.isEmpty() ? "My Movie Taste Grid" : s;
    }

    private static String normalizeCategoryKey(String raw) {
        if (raw == null) return null;
        String s = raw.strip();
        return VALID_CATEGORY_KEYS.contains(s) ? s : null;
    }

    private static String normalizeCustomLabel(String raw) {
        if (raw == null) return null;
        String s = raw.strip();
        if (s.isEmpty()) return null;
        return s.length() > 40 ? s.substring(0, 40).strip() : s;
    }

    private record GridRow(long id, String title, String layout, OffsetDateTime updatedAt) {}
    private record RawCell(int position, String categoryKey, String customLabel, Long movieId,
                           String movieTitle, Integer movieYear, String posterUrl, String directorName) {}

    record CreateGridRequest(String title, String layout) {}
    record CellInput(int position, String categoryKey, String customLabel, Long movieId) {}
    record UpdateGridRequest(String title, String layout, List<CellInput> cells) {}

    record GridSummary(long id, String title, String layout, int filledCount, int totalSlots, OffsetDateTime updatedAt) {}
    record GridFilm(long movieId, String title, Integer year, String posterUrl, String directorName) {}
    record GridCell(int position, String categoryKey, String customLabel, GridFilm film) {}
    record GridDetail(long id, String title, String layout, int totalSlots, OffsetDateTime updatedAt, List<GridCell> cells) {}
}
