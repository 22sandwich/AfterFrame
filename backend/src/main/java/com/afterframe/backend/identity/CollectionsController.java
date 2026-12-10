package com.afterframe.backend.identity;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.afterframe.backend.catalog.CatalogQueries;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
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
class CollectionsController {
    private static final int MAX_COLLECTIONS_PER_OWNER = 50;
    private static final int MAX_ITEMS_PER_COLLECTION = 200;

    private final JdbcClient jdbc;
    private final CatalogQueries catalog;

    CollectionsController(JdbcClient jdbc, CatalogQueries catalog) {
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    private static final String COLLECTION_COUNTS_JOIN = """
            LEFT JOIN LATERAL (
                SELECT count(*) AS item_count,
                       count(*) FILTER (WHERE COALESCE(m.media_type, 'MOVIE') = 'MOVIE') AS movie_count,
                       count(*) FILTER (WHERE m.media_type = 'TV_SERIES') AS tv_series_count,
                       count(*) FILTER (WHERE m.media_type = 'ANIME') AS anime_count,
                       count(*) FILTER (WHERE m.media_type = 'DOCUMENTARY') AS documentary_count
                FROM collection_items ci
                JOIN movies m ON m.id = ci.movie_id
                WHERE ci.collection_id = c.id
            ) counts ON true
            """;

    @GetMapping("/api/me/collections")
    ResponseEntity<CollectionsOverview> overview(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member) {
        long me = member.id();
        List<CollectionSummary> own = jdbc.sql("""
                SELECT c.id, c.title, c.description, c.visibility, c.owner_id,
                       u.display_name AS owner_name, c.updated_at,
                       COALESCE(counts.item_count, 0) AS item_count,
                       COALESCE(counts.movie_count, 0) AS movie_count,
                       COALESCE(counts.tv_series_count, 0) AS tv_series_count,
                       COALESCE(counts.anime_count, 0) AS anime_count,
                       COALESCE(counts.documentary_count, 0) AS documentary_count,
                       'OWNER' AS my_role
                FROM collections c
                JOIN users u ON u.id = c.owner_id
                """ + COLLECTION_COUNTS_JOIN + """
                WHERE c.owner_id = :me
                ORDER BY c.updated_at DESC, c.id DESC
                """)
                .param("me", me)
                .query(this::readSummary)
                .list();

        List<CollectionSummary> sharedWithMe = jdbc.sql("""
                SELECT c.id, c.title, c.description, c.visibility, c.owner_id,
                       u.display_name AS owner_name, c.updated_at,
                       COALESCE(counts.item_count, 0) AS item_count,
                       COALESCE(counts.movie_count, 0) AS movie_count,
                       COALESCE(counts.tv_series_count, 0) AS tv_series_count,
                       COALESCE(counts.anime_count, 0) AS anime_count,
                       COALESCE(counts.documentary_count, 0) AS documentary_count,
                       cm.role AS my_role
                FROM collection_members cm
                JOIN collections c ON c.id = cm.collection_id
                JOIN users u ON u.id = c.owner_id
                """ + COLLECTION_COUNTS_JOIN + """
                WHERE cm.user_id = :me
                  AND u.status = 'ACTIVE'
                ORDER BY c.updated_at DESC, c.id DESC
                """)
                .param("me", me)
                .query(this::readSummary)
                .list();

        List<CollectionSummary> friendVisible = jdbc.sql("""
                SELECT c.id, c.title, c.description, c.visibility, c.owner_id,
                       u.display_name AS owner_name, c.updated_at,
                       COALESCE(counts.item_count, 0) AS item_count,
                       COALESCE(counts.movie_count, 0) AS movie_count,
                       COALESCE(counts.tv_series_count, 0) AS tv_series_count,
                       COALESCE(counts.anime_count, 0) AS anime_count,
                       COALESCE(counts.documentary_count, 0) AS documentary_count,
                       'VIEWER' AS my_role
                FROM collections c
                JOIN users u ON u.id = c.owner_id
                JOIN friendships f ON f.status = 'ACCEPTED'
                  AND ((f.user_low_id = :me AND f.user_high_id = c.owner_id)
                       OR (f.user_high_id = :me AND f.user_low_id = c.owner_id))
                """ + COLLECTION_COUNTS_JOIN + """
                WHERE c.visibility = 'FRIENDS'
                  AND c.owner_id <> :me
                  AND u.status = 'ACTIVE'
                  AND NOT EXISTS (
                      SELECT 1 FROM collection_members cm
                      WHERE cm.collection_id = c.id AND cm.user_id = :me
                  )
                ORDER BY c.updated_at DESC, c.id DESC
                LIMIT 50
                """)
                .param("me", me)
                .query(this::readSummary)
                .list();

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CollectionsOverview(own, sharedWithMe, friendVisible));
    }

    @PostMapping("/api/me/collections")
    @Transactional
    ResponseEntity<CollectionSummary> create(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                             @RequestBody CollectionInput input) {
        long me = member.id();
        String title = validateTitle(input == null ? null : input.title());
        String description = validateDescription(input == null ? null : input.description());
        String visibility = validateVisibility(input == null ? null : input.visibility());

        int existingCount = jdbc.sql("SELECT count(*) FROM collections WHERE owner_id = :me")
                .param("me", me).query(Integer.class).single();
        if (existingCount >= MAX_COLLECTIONS_PER_OWNER) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "You can create up to " + MAX_COLLECTIONS_PER_OWNER + " collections.");
        }

        long id = jdbc.sql("""
                INSERT INTO collections (owner_id, title, description, visibility)
                VALUES (:owner, :title, :description, :visibility)
                RETURNING id
                """)
                .param("owner", me)
                .param("title", title)
                .param("description", description, Types.VARCHAR)
                .param("visibility", visibility)
                .query(Long.class).single();

        CollectionSummary created = jdbc.sql("""
                SELECT c.id, c.title, c.description, c.visibility, c.owner_id,
                       u.display_name AS owner_name, c.updated_at,
                       0 AS item_count, 0 AS movie_count, 0 AS tv_series_count,
                       0 AS anime_count, 0 AS documentary_count, 'OWNER' AS my_role
                FROM collections c
                JOIN users u ON u.id = c.owner_id
                WHERE c.id = :id
                """)
                .param("id", id)
                .query(this::readSummary)
                .single();
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(created);
    }

    @GetMapping("/api/me/collections/{id}")
    ResponseEntity<CollectionDetail> detail(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                            @PathVariable long id) {
        long me = member.id();
        Access access = requireAccess(me, id);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loadDetail(access));
    }

    @PutMapping("/api/me/collections/{id}")
    @Transactional
    ResponseEntity<CollectionDetail> update(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                            @PathVariable long id,
                                            @RequestBody CollectionInput input) {
        long me = member.id();
        Access access = requireOwner(me, id);
        String title = validateTitle(input == null ? null : input.title());
        String description = validateDescription(input == null ? null : input.description());
        String visibility = validateVisibility(input == null ? null : input.visibility());
        jdbc.sql("""
                UPDATE collections
                SET title = :title, description = :description, visibility = :visibility,
                    updated_at = statement_timestamp()
                WHERE id = :id
                """)
                .param("title", title)
                .param("description", description, Types.VARCHAR)
                .param("visibility", visibility)
                .param("id", access.collectionId())
                .update();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loadDetail(access));
    }

    @DeleteMapping("/api/me/collections/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void delete(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member, @PathVariable long id) {
        requireOwner(member.id(), id);
        jdbc.sql("DELETE FROM collections WHERE id = :id").param("id", id).update();
    }

    @PostMapping("/api/me/collections/{id}/items")
    @Transactional
    ResponseEntity<CollectionDetail> addItem(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                             @PathVariable long id,
                                             @RequestBody AddItemInput input) {
        long me = member.id();
        Access access = requireEditorOrOwner(me, id);
        if (input == null || input.movieId() == null || input.movieId() < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Specify a valid movieId.");
        }
        boolean filmExists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM movies WHERE id = :movieId)")
                .param("movieId", input.movieId()).query(Boolean.class).single();
        if (!filmExists) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Film not found.");
        }
        int itemCount = jdbc.sql("SELECT count(*) FROM collection_items WHERE collection_id = :id")
                .param("id", id).query(Integer.class).single();
        if (itemCount >= MAX_ITEMS_PER_COLLECTION) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A collection can hold up to " + MAX_ITEMS_PER_COLLECTION + " films.");
        }
        Integer nextPos = jdbc.sql("SELECT coalesce(max(position), -1) + 1 FROM collection_items WHERE collection_id = :id")
                .param("id", id).query(Integer.class).single();
        try {
            jdbc.sql("""
                    INSERT INTO collection_items (collection_id, movie_id, position, added_by)
                    VALUES (:id, :movieId, :pos, :addedBy)
                    """)
                    .param("id", id)
                    .param("movieId", input.movieId())
                    .param("pos", nextPos == null ? 0 : nextPos)
                    .param("addedBy", me)
                    .update();
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This film is already in the collection.");
        }
        touchCollection(id);
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(loadDetail(access));
    }

    @DeleteMapping("/api/me/collections/{id}/items/{movieId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void removeItem(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                    @PathVariable long id,
                    @PathVariable long movieId) {
        requireEditorOrOwner(member.id(), id);
        int deleted = jdbc.sql("DELETE FROM collection_items WHERE collection_id = :id AND movie_id = :movieId")
                .param("id", id).param("movieId", movieId).update();
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Film is not in this collection.");
        }
        touchCollection(id);
    }

    @PutMapping("/api/me/collections/{id}/items/order")
    @Transactional
    ResponseEntity<CollectionDetail> reorder(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                             @PathVariable long id,
                                             @RequestBody ReorderInput input) {
        Access access = requireEditorOrOwner(member.id(), id);
        if (input == null || input.movieIds() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide movieIds in desired order.");
        }
        Set<Long> uniqueIds = new LinkedHashSet<>(input.movieIds());
        int pos = 0;
        for (Long movieId : uniqueIds) {
            if (movieId == null || movieId < 1) continue;
            jdbc.sql("""
                    UPDATE collection_items SET position = :pos
                    WHERE collection_id = :id AND movie_id = :movieId
                    """)
                    .param("pos", pos++)
                    .param("id", id)
                    .param("movieId", movieId)
                    .update();
        }
        touchCollection(id);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loadDetail(access));
    }

    @PutMapping("/api/me/collections/{id}/members")
    @Transactional
    ResponseEntity<CollectionDetail> upsertMember(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                                  @PathVariable long id,
                                                  @RequestBody CollaboratorInput input) {
        long me = member.id();
        Access access = requireOwner(me, id);
        if (input == null || input.userId() == null || input.userId() < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Specify a valid friend userId.");
        }
        if (input.userId() == me) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You are already the owner of this collection.");
        }
        String role = validateMemberRole(input.role());
        long low = Math.min(me, input.userId());
        long high = Math.max(me, input.userId());
        boolean isFriend = jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM friendships f
                    JOIN users u ON u.id = :target
                    WHERE f.user_low_id = :low AND f.user_high_id = :high
                      AND f.status = 'ACCEPTED' AND u.status = 'ACTIVE'
                )
                """)
                .param("low", low).param("high", high).param("target", input.userId())
                .query(Boolean.class).single();
        if (!isFriend) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "You can only share collections directly with accepted friends.");
        }
        jdbc.sql("""
                INSERT INTO collection_members (collection_id, user_id, role)
                VALUES (:id, :userId, :role)
                ON CONFLICT (collection_id, user_id) DO UPDATE SET role = EXCLUDED.role
                """)
                .param("id", id)
                .param("userId", input.userId())
                .param("role", role)
                .update();
        touchCollection(id);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loadDetail(access));
    }

    @DeleteMapping("/api/me/collections/{id}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void leaveCollection(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                         @PathVariable long id) {
        if (id < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a positive collection ID.");
        }
        int deleted = jdbc.sql("DELETE FROM collection_members WHERE collection_id = :id AND user_id = :me")
                .param("id", id).param("me", member.id()).update();
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "You are not a collaborator on this collection.");
        }
        touchCollection(id);
    }

    @DeleteMapping("/api/me/collections/{id}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void removeMember(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                      @PathVariable long id,
                      @PathVariable long userId) {
        long me = member.id();
        if (me != userId) {
            requireOwner(me, id);
        }
        int deleted = jdbc.sql("DELETE FROM collection_members WHERE collection_id = :id AND user_id = :userId")
                .param("id", id).param("userId", userId).update();
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Collaborator not found.");
        }
        touchCollection(id);
    }

    @GetMapping("/api/me/movies/{movieId}/collections")
    ResponseEntity<List<FilmCollectionMembership>> movieCollections(
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
            @PathVariable long movieId) {
        long me = member.id();
        var list = jdbc.sql("""
                SELECT c.id, c.title,
                       CASE WHEN c.owner_id = :me THEN 'OWNER' ELSE cm.role END AS my_role,
                       EXISTS (
                           SELECT 1 FROM collection_items ci
                           WHERE ci.collection_id = c.id AND ci.movie_id = :movieId
                       ) AS contains_film
                FROM collections c
                LEFT JOIN collection_members cm ON cm.collection_id = c.id AND cm.user_id = :me
                WHERE c.owner_id = :me OR cm.role = 'EDITOR'
                ORDER BY c.updated_at DESC, c.id DESC
                """)
                .param("me", me)
                .param("movieId", movieId)
                .query((rs, idx) -> new FilmCollectionMembership(
                        rs.getLong("id"),
                        rs.getString("title"),
                        rs.getString("my_role"),
                        rs.getBoolean("contains_film")))
                .list();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(list);
    }

    private CollectionDetail loadDetail(Access access) {
        var meta = jdbc.sql("""
                SELECT c.id, c.title, c.description, c.visibility, c.owner_id,
                       u.display_name AS owner_name, c.updated_at,
                       COALESCE(counts.item_count, 0) AS item_count,
                       COALESCE(counts.movie_count, 0) AS movie_count,
                       COALESCE(counts.tv_series_count, 0) AS tv_series_count,
                       COALESCE(counts.anime_count, 0) AS anime_count,
                       COALESCE(counts.documentary_count, 0) AS documentary_count,
                       :myRole AS my_role
                FROM collections c
                JOIN users u ON u.id = c.owner_id
                """ + COLLECTION_COUNTS_JOIN + """
                WHERE c.id = :id
                """)
                .param("id", access.collectionId())
                .param("myRole", access.role())
                .query(this::readSummary)
                .single();

        var rawItems = jdbc.sql("""
                SELECT ci.movie_id, m.title, m.year, m.runtime_minutes, m.media_type,
                       sd.season_count,
                       p.poster_path, imdb.average_rating AS imdb_rating,
                       ci.position, ci.added_by, u.display_name AS added_by_name
                FROM collection_items ci
                JOIN movies m ON m.id = ci.movie_id
                LEFT JOIN series_details sd ON sd.movie_id = m.id
                LEFT JOIN movie_posters p ON p.movie_id = m.id
                LEFT JOIN movie_imdb_ratings imdb ON imdb.movie_id = m.id
                LEFT JOIN users u ON u.id = ci.added_by
                WHERE ci.collection_id = :id
                ORDER BY ci.position ASC, ci.added_at ASC, ci.movie_id ASC
                """)
                .param("id", access.collectionId())
                .query((rs, idx) -> {
                    String path = rs.getString("poster_path");
                    Long addedBy = rs.getObject("added_by", Long.class);
                    String mediaType = rs.getString("media_type");
                    return new CollectionFilm(
                            rs.getLong("movie_id"),
                            rs.getString("title"),
                            rs.getObject("year", Integer.class),
                            rs.getObject("runtime_minutes", Integer.class),
                            path == null ? null : "https://image.tmdb.org/t/p/w342" + path,
                            rs.getBigDecimal("imdb_rating"),
                            rs.getInt("position"),
                            addedBy == null ? null : safeName(rs.getString("added_by_name"), addedBy),
                            mediaType == null ? "MOVIE" : mediaType,
                            rs.getObject("season_count", Integer.class));
                })
                .list();

        var localized = catalog.localizedTitles(rawItems.stream().map(CollectionFilm::movieId).toList());
        List<CollectionFilm> items = localized.isEmpty() ? rawItems : rawItems.stream()
                .map(item -> new CollectionFilm(
                        item.movieId(),
                        localized.getOrDefault(item.movieId(), item.title()),
                        item.year(), item.runtimeMinutes(), item.posterUrl(),
                        item.imdbRating(), item.position(), item.addedByName(), item.mediaType(), item.totalSeasons()))
                .toList();

        List<Collaborator> collaborators = ("OWNER".equals(access.role()) || "EDITOR".equals(access.role()))
                ? jdbc.sql("""
                        SELECT cm.user_id, u.display_name, u.avatar_png IS NOT NULL AS has_avatar, cm.role
                        FROM collection_members cm
                        JOIN users u ON u.id = cm.user_id
                        WHERE cm.collection_id = :id AND u.status = 'ACTIVE'
                        ORDER BY cm.added_at ASC, cm.user_id ASC
                        """)
                        .param("id", access.collectionId())
                        .query((rs, idx) -> new Collaborator(
                                rs.getLong("user_id"),
                                safeName(rs.getString("display_name"), rs.getLong("user_id")),
                                rs.getBoolean("has_avatar"),
                                rs.getString("role")))
                        .list()
                : List.of();

        boolean canLeave = access.directMember() && !"OWNER".equals(access.role());
        return new CollectionDetail(meta, items, collaborators, canLeave);
    }

    private Access requireAccess(long userId, long collectionId) {
        if (collectionId < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a positive collection ID.");
        }
        return jdbc.sql("""
                SELECT c.id,
                       (cm.role IS NOT NULL) AS direct_member,
                       CASE
                           WHEN c.owner_id = :me THEN 'OWNER'
                           WHEN cm.role IS NOT NULL THEN cm.role
                           WHEN c.visibility = 'FRIENDS' AND EXISTS (
                               SELECT 1 FROM friendships f
                               WHERE f.status = 'ACCEPTED'
                                 AND ((f.user_low_id = :me AND f.user_high_id = c.owner_id)
                                      OR (f.user_high_id = :me AND f.user_low_id = c.owner_id))
                           ) THEN 'VIEWER'
                           ELSE NULL
                       END AS access_role
                FROM collections c
                JOIN users owner ON owner.id = c.owner_id
                LEFT JOIN collection_members cm ON cm.collection_id = c.id AND cm.user_id = :me
                WHERE c.id = :id AND owner.status = 'ACTIVE'
                """)
                .param("me", userId)
                .param("id", collectionId)
                .query((rs, idx) -> new Access(
                        rs.getLong("id"),
                        rs.getString("access_role"),
                        rs.getBoolean("direct_member")))
                .optional()
                .filter(a -> a.role() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection not found."));
    }

    private Access requireOwner(long userId, long collectionId) {
        Access access = requireAccess(userId, collectionId);
        if (!"OWNER".equals(access.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the collection owner can perform this action.");
        }
        return access;
    }

    private Access requireEditorOrOwner(long userId, long collectionId) {
        Access access = requireAccess(userId, collectionId);
        if (!"OWNER".equals(access.role()) && !"EDITOR".equals(access.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have permission to edit this collection.");
        }
        return access;
    }

    private void touchCollection(long collectionId) {
        jdbc.sql("UPDATE collections SET updated_at = statement_timestamp() WHERE id = :id")
                .param("id", collectionId).update();
    }

    private CollectionSummary readSummary(java.sql.ResultSet rs, int idx) throws java.sql.SQLException {
        long ownerId = rs.getLong("owner_id");
        return new CollectionSummary(
                rs.getLong("id"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("visibility"),
                ownerId,
                safeName(rs.getString("owner_name"), ownerId),
                rs.getObject("updated_at", OffsetDateTime.class),
                rs.getInt("item_count"),
                rs.getInt("movie_count"),
                rs.getInt("tv_series_count"),
                rs.getInt("anime_count"),
                rs.getInt("documentary_count"),
                rs.getString("my_role"));
    }

    private static String validateTitle(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a collection title.");
        }
        String trimmed = raw.strip();
        if (trimmed.codePointCount(0, trimmed.length()) > 80) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep collection titles within 80 characters.");
        }
        return trimmed;
    }

    private static String validateDescription(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.strip();
        if (trimmed.codePointCount(0, trimmed.length()) > 400) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep descriptions within 400 characters.");
        }
        return trimmed;
    }

    private static String validateVisibility(String raw) {
        if (raw == null || raw.isBlank()) return "PRIVATE";
        String upper = raw.strip().toUpperCase(java.util.Locale.ROOT);
        if ("PRIVATE".equals(upper) || "FRIENDS".equals(upper)) return upper;
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Visibility must be PRIVATE or FRIENDS.");
    }

    private static String validateMemberRole(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Role must be EDITOR or VIEWER.");
        }
        String upper = raw.strip().toUpperCase(java.util.Locale.ROOT);
        if ("EDITOR".equals(upper) || "VIEWER".equals(upper)) return upper;
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Role must be EDITOR or VIEWER.");
    }

    private static String safeName(String displayName, long userId) {
        return (displayName == null || displayName.isBlank()) ? "Member #" + userId : displayName;
    }

    private record Access(long collectionId, String role, boolean directMember) {}

    record CollectionInput(String title, String description, String visibility) {}
    record AddItemInput(Long movieId) {}
    record ReorderInput(List<Long> movieIds) {}
    record CollaboratorInput(Long userId, String role) {}

    record CollectionSummary(long id, String title, String description, String visibility,
                             long ownerId, String ownerName, OffsetDateTime updatedAt,
                             int itemCount, int movieCount, int tvSeriesCount, int animeCount,
                             int documentaryCount, String myRole) {}

    record CollectionFilm(long movieId, String title, Integer year, Integer runtimeMinutes,
                          String posterUrl, BigDecimal imdbRating, int position, String addedByName,
                          String mediaType, Integer totalSeasons) {}

    record Collaborator(long userId, String displayName, boolean hasAvatar, String role) {}

    record CollectionDetail(CollectionSummary collection, List<CollectionFilm> items,
                            List<Collaborator> collaborators, boolean canLeave) {}

    record CollectionsOverview(List<CollectionSummary> own, List<CollectionSummary> sharedWithMe,
                               List<CollectionSummary> friendVisible) {}

    record FilmCollectionMembership(long id, String title, String myRole, boolean containsFilm) {}
}
