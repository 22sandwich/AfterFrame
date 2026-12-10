package com.afterframe.backend.identity;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import com.afterframe.backend.catalog.CatalogQueries;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class FriendsController {
    private static final int SEARCH_LIMIT = 20;
    private final JdbcClient jdbc;
    private final CatalogQueries catalog;

    FriendsController(JdbcClient jdbc, CatalogQueries catalog) {
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    @GetMapping("/api/me/friends")
    ResponseEntity<FriendsOverview> list(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member) {
        long me = member.id();
        var rows = jdbc.sql("""
                SELECT CASE WHEN f.user_low_id = :me THEN f.user_high_id ELSE f.user_low_id END AS other_id,
                       u.display_name,
                       u.avatar_png IS NOT NULL AS has_avatar,
                       f.requester_id,
                       f.status,
                       f.created_at,
                       f.accepted_at
                FROM friendships f
                JOIN users u ON u.id = CASE WHEN f.user_low_id = :me THEN f.user_high_id ELSE f.user_low_id END
                WHERE (f.user_low_id = :me OR f.user_high_id = :me)
                  AND u.status = 'ACTIVE'
                ORDER BY COALESCE(f.accepted_at, f.created_at) DESC, other_id ASC
                """)
                .param("me", me)
                .query((row, index) -> new FriendshipRow(
                        row.getLong("other_id"),
                        row.getString("display_name"),
                        row.getBoolean("has_avatar"),
                        row.getLong("requester_id"),
                        row.getString("status"),
                        row.getObject("created_at", OffsetDateTime.class),
                        row.getObject("accepted_at", OffsetDateTime.class)))
                .list();

        List<FriendCard> friends = new ArrayList<>();
        List<FriendCard> incoming = new ArrayList<>();
        List<FriendCard> outgoing = new ArrayList<>();
        for (var row : rows) {
            String name = safeName(row.displayName(), row.otherId());
            if ("ACCEPTED".equals(row.status())) {
                friends.add(new FriendCard(row.otherId(), name, row.hasAvatar(), "FRIENDS", row.acceptedAt()));
            } else if (row.requesterId() == me) {
                outgoing.add(new FriendCard(row.otherId(), name, row.hasAvatar(), "OUTGOING_PENDING", row.createdAt()));
            } else {
                incoming.add(new FriendCard(row.otherId(), name, row.hasAvatar(), "INCOMING_PENDING", row.createdAt()));
            }
        }
        boolean ratingsShareVisible = jdbc.sql("SELECT ratings_share_visible FROM users WHERE id = :me")
                .param("me", me).query(Boolean.class).single();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new FriendsOverview(friends, incoming, outgoing, ratingsShareVisible));
    }

    @PutMapping("/api/me/friends/sharing")
    ResponseEntity<SharingSettings> updateSharing(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                                  @RequestBody SharingSettings input) {
        if (input == null || input.ratingsShareVisible() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Specify ratingsShareVisible.");
        }
        jdbc.sql("UPDATE users SET ratings_share_visible = :visible WHERE id = :me")
                .param("visible", input.ratingsShareVisible())
                .param("me", member.id()).update();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new SharingSettings(input.ratingsShareVisible()));
    }

    @GetMapping("/api/me/movies/{movieId}/friend-ratings")
    ResponseEntity<List<FriendMovieRating>> movieFriendRatings(
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
            @PathVariable long movieId) {
        if (movieId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid movie ID.");
        }
        long me = member.id();
        List<FriendMovieRating> ratings = jdbc.sql("""
                SELECT u.id,
                       u.display_name,
                       u.avatar_png IS NOT NULL AS has_avatar,
                       r.half_stars / 2.0 AS rating
                FROM friendships f
                JOIN users u ON u.id = CASE WHEN f.user_low_id = :me THEN f.user_high_id ELSE f.user_low_id END
                JOIN movie_ratings r ON r.user_id = u.id AND r.movie_id = :movieId
                WHERE (f.user_low_id = :me OR f.user_high_id = :me)
                  AND f.status = 'ACCEPTED'
                  AND u.status = 'ACTIVE'
                  AND u.ratings_share_visible = true
                ORDER BY r.half_stars DESC, lower(coalesce(u.display_name, '')) ASC, u.id ASC
                """)
                .param("me", me)
                .param("movieId", movieId)
                .query((row, index) -> {
                    long id = row.getLong("id");
                    return new FriendMovieRating(id, safeName(row.getString("display_name"), id),
                            row.getBoolean("has_avatar"), row.getDouble("rating"));
                })
                .list();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ratings);
    }

    @GetMapping("/api/me/friends/search")
    ResponseEntity<List<FriendCard>> search(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                            @RequestParam String query) {
        String trimmed = query == null ? "" : query.strip();
        if (trimmed.length() < 2 || trimmed.length() > 40) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Enter 2 to 40 characters to search members by display name.");
        }
        long me = member.id();
        String pattern = "%" + escapeLike(trimmed.toLowerCase(Locale.ROOT)) + "%";
        List<FriendCard> results = jdbc.sql("""
                SELECT u.id,
                       u.display_name,
                       u.avatar_png IS NOT NULL AS has_avatar,
                       f.status,
                       f.requester_id
                FROM users u
                LEFT JOIN friendships f
                  ON f.user_low_id = LEAST(:me, u.id)
                 AND f.user_high_id = GREATEST(:me, u.id)
                WHERE u.id <> :me
                  AND u.status = 'ACTIVE'
                  AND u.display_name IS NOT NULL
                  AND lower(u.display_name) LIKE :pattern ESCAPE '\\'
                ORDER BY (lower(u.display_name) = lower(:exact)) DESC,
                         lower(u.display_name) ASC,
                         u.id ASC
                LIMIT :limit
                """)
                .param("me", me)
                .param("pattern", pattern)
                .param("exact", trimmed)
                .param("limit", SEARCH_LIMIT)
                .query((row, index) -> {
                    String status = row.getString("status");
                    long requesterId = row.getLong("requester_id");
                    String rel = relationshipState(me, status, requesterId);
                    return new FriendCard(row.getLong("id"), row.getString("display_name"),
                            row.getBoolean("has_avatar"), rel, null);
                })
                .list();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(results);
    }

    @PostMapping("/api/me/friends/requests")
    @Transactional
    ResponseEntity<RelationshipResult> sendRequest(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                                   @RequestBody FriendRequestInput input) {
        if (input == null || input.targetUserId() == null || input.targetUserId() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Specify a valid member ID.");
        }
        long me = member.id();
        long target = input.targetUserId();
        if (me == target) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot send a friend request to yourself.");
        }
        boolean activeTarget = jdbc.sql("SELECT count(*) FROM users WHERE id = :id AND status = 'ACTIVE'")
                .param("id", target).query(Long.class).single() > 0;
        if (!activeTarget) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found.");
        }

        long low = Math.min(me, target);
        long high = Math.max(me, target);
        var existing = jdbc.sql("""
                SELECT status, requester_id FROM friendships
                WHERE user_low_id = :low AND user_high_id = :high
                FOR UPDATE
                """)
                .param("low", low).param("high", high)
                .query((row, index) -> new ExistingEdge(row.getString("status"), row.getLong("requester_id")))
                .optional();

        if (existing.isPresent()) {
            var edge = existing.get();
            if ("ACCEPTED".equals(edge.status())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "You are already friends.");
            }
            if (edge.requesterId() == me) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Friend request already sent.");
            }
            // Mutual pending request: atomically accept.
            jdbc.sql("""
                    UPDATE friendships
                    SET status = 'ACCEPTED', accepted_at = statement_timestamp()
                    WHERE user_low_id = :low AND user_high_id = :high
                    """)
                    .param("low", low).param("high", high).update();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(new RelationshipResult(target, "FRIENDS"));
        }

        jdbc.sql("""
                INSERT INTO friendships (user_low_id, user_high_id, requester_id, status)
                VALUES (:low, :high, :me, 'PENDING')
                """)
                .param("low", low).param("high", high).param("me", me).update();
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(new RelationshipResult(target, "OUTGOING_PENDING"));
    }

    @PostMapping("/api/me/friends/requests/{otherUserId}/accept")
    @Transactional
    ResponseEntity<RelationshipResult> accept(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                              @PathVariable long otherUserId) {
        long me = member.id();
        if (otherUserId <= 0 || otherUserId == me) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid member ID.");
        }
        long low = Math.min(me, otherUserId);
        long high = Math.max(me, otherUserId);
        int updated = jdbc.sql("""
                UPDATE friendships
                SET status = 'ACCEPTED', accepted_at = statement_timestamp()
                WHERE user_low_id = :low AND user_high_id = :high
                  AND status = 'PENDING'
                  AND requester_id = :other
                """)
                .param("low", low).param("high", high).param("other", otherUserId).update();
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No pending incoming friend request found.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new RelationshipResult(otherUserId, "FRIENDS"));
    }

    @PostMapping("/api/me/friends/requests/{otherUserId}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void decline(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member, @PathVariable long otherUserId) {
        long me = member.id();
        long low = Math.min(me, otherUserId);
        long high = Math.max(me, otherUserId);
        int deleted = jdbc.sql("""
                DELETE FROM friendships
                WHERE user_low_id = :low AND user_high_id = :high
                  AND status = 'PENDING'
                  AND requester_id = :other
                """)
                .param("low", low).param("high", high).param("other", otherUserId).update();
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No pending incoming friend request found.");
        }
    }

    @DeleteMapping("/api/me/friends/requests/{otherUserId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void cancel(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member, @PathVariable long otherUserId) {
        long me = member.id();
        long low = Math.min(me, otherUserId);
        long high = Math.max(me, otherUserId);
        int deleted = jdbc.sql("""
                DELETE FROM friendships
                WHERE user_low_id = :low AND user_high_id = :high
                  AND status = 'PENDING'
                  AND requester_id = :me
                """)
                .param("low", low).param("high", high).param("me", me).update();
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No pending outgoing friend request found.");
        }
    }

    @DeleteMapping("/api/me/friends/{otherUserId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void removeFriend(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member, @PathVariable long otherUserId) {
        long me = member.id();
        long low = Math.min(me, otherUserId);
        long high = Math.max(me, otherUserId);
        int deleted = jdbc.sql("""
                DELETE FROM friendships
                WHERE user_low_id = :low AND user_high_id = :high
                  AND status = 'ACCEPTED'
                """)
                .param("low", low).param("high", high).update();
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Friendship not found.");
        }
        // Revoke any direct collection collaboration between these two users immediately.
        jdbc.sql("""
                DELETE FROM collection_members cm
                USING collections c
                WHERE cm.collection_id = c.id
                  AND ((c.owner_id = :me AND cm.user_id = :other)
                       OR (c.owner_id = :other AND cm.user_id = :me))
                """)
                .param("me", me).param("other", otherUserId).update();
    }

    @GetMapping("/api/members/{id}")
    ResponseEntity<MemberPublicProfile> memberProfile(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                                      @PathVariable long id) {
        if (id <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid member ID.");
        }
        long me = member.id();
        var target = jdbc.sql("""
                SELECT id, display_name, avatar_png IS NOT NULL AS has_avatar,
                       director_ranking_share_visible, ratings_share_visible
                FROM users
                WHERE id = :id AND status = 'ACTIVE'
                """)
                .param("id", id)
                .query((row, index) -> new TargetMember(
                        row.getLong("id"),
                        row.getString("display_name"),
                        row.getBoolean("has_avatar"),
                        row.getBoolean("director_ranking_share_visible"),
                        row.getBoolean("ratings_share_visible")))
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found."));

        boolean isSelf = me == id;
        String rel = "NONE";
        if (isSelf) {
            rel = "SELF";
        } else {
            long low = Math.min(me, id);
            long high = Math.max(me, id);
            var edge = jdbc.sql("""
                    SELECT status, requester_id FROM friendships
                    WHERE user_low_id = :low AND user_high_id = :high
                    """)
                    .param("low", low).param("high", high)
                    .query((row, index) -> new ExistingEdge(row.getString("status"), row.getLong("requester_id")))
                    .optional();
            if (edge.isPresent()) {
                rel = relationshipState(me, edge.get().status(), edge.get().requesterId());
            }
        }

        boolean canViewDirectorRanking = isSelf || ("FRIENDS".equals(rel) && target.shareDirectorRanking());
        List<DirectorAffinityController.DirectorEntry> directorAffinity = canViewDirectorRanking
                ? DirectorAffinityController.queryEntries(jdbc, target.id())
                : null;
        boolean canViewRatings = isSelf || ("FRIENDS".equals(rel) && target.shareRatings());
        List<RatedFilmCard> ratedFilms = canViewRatings ? queryRatedFilms(target.id()) : null;

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new MemberPublicProfile(
                        target.id(),
                        safeName(target.displayName(), target.id()),
                        target.hasAvatar(),
                        rel,
                        isSelf,
                        canViewDirectorRanking,
                        DirectorAffinityController.QUALIFIED_THRESHOLD,
                        directorAffinity,
                        canViewRatings,
                        ratedFilms));
    }

    private List<RatedFilmCard> queryRatedFilms(long userId) {
        List<RatedFilmCard> raw = jdbc.sql("""
                SELECT m.id,
                       m.title,
                       m.year,
                       p.poster_path,
                       r.half_stars / 2.0 AS rating,
                       COALESCE(m.media_type, 'MOVIE') AS media_type
                FROM movie_ratings r
                JOIN movies m ON m.id = r.movie_id
                LEFT JOIN movie_posters p ON p.movie_id = m.id
                WHERE r.user_id = :owner
                ORDER BY r.half_stars DESC, m.year DESC NULLS LAST, m.id ASC
                LIMIT 500
                """)
                .param("owner", userId)
                .query((row, index) -> {
                    String path = row.getString("poster_path");
                    String posterUrl = path == null ? null : "https://image.tmdb.org/t/p/w342" + path;
                    return new RatedFilmCard(
                            row.getLong("id"),
                            row.getString("title"),
                            row.getObject("year", Integer.class),
                            posterUrl,
                            row.getDouble("rating"),
                            row.getString("media_type"));
                })
                .list();
        if (raw.isEmpty()) return raw;
        var localized = catalog.localizedTitles(raw.stream().map(RatedFilmCard::movieId).toList());
        if (localized.isEmpty()) return raw;
        return raw.stream()
                .map(card -> new RatedFilmCard(card.movieId(), localized.getOrDefault(card.movieId(), card.title()),
                        card.year(), card.posterUrl(), card.rating(), card.mediaType()))
                .toList();
    }

    @GetMapping("/api/members/{id}/avatar")
    ResponseEntity<byte[]> memberAvatar(@PathVariable long id) {
        byte[] avatar = jdbc.sql("SELECT avatar_png FROM users WHERE id = :id AND status = 'ACTIVE' AND avatar_png IS NOT NULL")
                .param("id", id)
                .query((row, index) -> row.getBytes("avatar_png"))
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .contentType(MediaType.IMAGE_PNG)
                .body(avatar);
    }

    private static String relationshipState(long me, String status, long requesterId) {
        if (status == null) return "NONE";
        if ("ACCEPTED".equals(status)) return "FRIENDS";
        return requesterId == me ? "OUTGOING_PENDING" : "INCOMING_PENDING";
    }

    private static String safeName(String displayName, long id) {
        return (displayName == null || displayName.isBlank()) ? "Member #" + id : displayName;
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private record FriendshipRow(long otherId, String displayName, boolean hasAvatar, long requesterId,
                                 String status, OffsetDateTime createdAt, OffsetDateTime acceptedAt) {}
    private record ExistingEdge(String status, long requesterId) {}
    private record TargetMember(long id, String displayName, boolean hasAvatar,
                                boolean shareDirectorRanking, boolean shareRatings) {}

    record FriendCard(long id, String displayName, boolean hasAvatar, String relationshipStatus, OffsetDateTime since) {}
    record FriendsOverview(List<FriendCard> friends, List<FriendCard> incomingRequests,
                           List<FriendCard> outgoingRequests, boolean ratingsShareVisible) {}
    record SharingSettings(Boolean ratingsShareVisible) {}
    record FriendRequestInput(Long targetUserId) {}
    record RelationshipResult(long targetUserId, String relationshipStatus) {}
    record RatedFilmCard(long movieId, String title, Integer year, String posterUrl, double rating, String mediaType) {}
    record FriendMovieRating(long userId, String displayName, boolean hasAvatar, double rating) {}
    record MemberPublicProfile(long id, String displayName, boolean hasAvatar, String relationshipStatus,
                               boolean isSelf, boolean directorRankingVisible, int qualifiedThreshold,
                               List<DirectorAffinityController.DirectorEntry> directorAffinity,
                               boolean ratingsVisible, List<RatedFilmCard> ratedFilms) {}
}
