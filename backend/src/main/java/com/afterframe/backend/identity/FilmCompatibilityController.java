package com.afterframe.backend.identity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class FilmCompatibilityController {
    private static final int MIN_FILMS_EACH = 3;

    private final JdbcClient jdbc;
    private final CatalogQueries catalog;

    FilmCompatibilityController(JdbcClient jdbc, CatalogQueries catalog) {
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    @GetMapping("/api/me/friends/{friendId}/compatibility")
    ResponseEntity<CompatibilityResponse> get(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                              @PathVariable long friendId,
                                              @RequestParam(defaultValue = "MOVIE") String mediaType) {
        long me = member.id();
        if (friendId < 1 || friendId == me) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an accepted friend to compare film taste.");
        }
        String normalizedType = normalizeMediaType(mediaType);

        long low = Math.min(me, friendId);
        long high = Math.max(me, friendId);
        FriendshipConsent row = jdbc.sql("""
                SELECT f.match_consent_low, f.match_consent_high,
                       u.display_name, u.avatar_png IS NOT NULL AS has_avatar,
                       u.ratings_share_visible
                FROM friendships f
                JOIN users u ON u.id = :friendId AND u.status = 'ACTIVE'
                WHERE f.user_low_id = :low AND f.user_high_id = :high AND f.status = 'ACCEPTED'
                """)
                .param("friendId", friendId)
                .param("low", low)
                .param("high", high)
                .query((rs, idx) -> new FriendshipConsent(
                        rs.getBoolean("match_consent_low"),
                        rs.getBoolean("match_consent_high"),
                        rs.getString("display_name"),
                        rs.getBoolean("has_avatar"),
                        rs.getBoolean("ratings_share_visible")))
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Accepted friendship not found."));

        boolean myConsent = me == low ? row.consentLow() : row.consentHigh();
        boolean friendConsent = me == low ? row.consentHigh() : row.consentLow();
        boolean active = myConsent && friendConsent;

        String friendName = (row.displayName() == null || row.displayName().isBlank())
                ? "Member #" + friendId
                : row.displayName().strip();
        FriendInfo friend = new FriendInfo(friendId, friendName, row.hasAvatar(), row.ratingsShareVisible());

        if (!active) {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(new CompatibilityResponse(friend, myConsent, friendConsent, false, null));
        }

        CompatibilityReport report = computeReport(me, friendId, normalizedType, row.ratingsShareVisible());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CompatibilityResponse(friend, myConsent, friendConsent, true, report));
    }

    private static String normalizeMediaType(String raw) {
        if (raw == null) return "MOVIE";
        return switch (raw.strip().toUpperCase(java.util.Locale.ROOT)) {
            case "TV_SERIES", "ANIME", "DOCUMENTARY" -> raw.strip().toUpperCase(java.util.Locale.ROOT);
            default -> "MOVIE";
        };
    }

    private CompatibilityReport computeReport(long me, long friendId, String mediaType, boolean friendSharesRatings) {
        Map<Long, Integer> myFilms = loadUserFilmRatings(me, mediaType);
        Map<Long, Integer> friendFilms = loadUserFilmRatings(friendId, mediaType);

        int myFilmCount = myFilms.size();
        int friendFilmCount = friendFilms.size();

        Set<Long> commonIds = new HashSet<>(myFilms.keySet());
        commonIds.retainAll(friendFilms.keySet());
        int commonWatchedCount = commonIds.size();
        int onlyMeCount = myFilmCount - commonWatchedCount;
        int onlyFriendCount = friendFilmCount - commonWatchedCount;

        int commonRatedCount = 0;
        double ratingDiffSum = 0.0;
        for (Long movieId : commonIds) {
            Integer myHalf = myFilms.get(movieId);
            Integer frHalf = friendFilms.get(movieId);
            if (myHalf != null && frHalf != null) {
                commonRatedCount++;
                ratingDiffSum += Math.abs(myHalf - frHalf);
            }
        }

        Map<String, Double> myGenres = loadFeatureWeights(me, "GENRE", mediaType);
        Map<String, Double> friendGenres = loadFeatureWeights(friendId, "GENRE", mediaType);
        Map<Long, DirectorWeight> myDirectors = loadDirectorWeights(me, mediaType);
        Map<Long, DirectorWeight> friendDirectors = loadDirectorWeights(friendId, mediaType);
        Map<Integer, Double> myDecades = loadDecadeWeights(me, mediaType);
        Map<Integer, Double> friendDecades = loadDecadeWeights(friendId, mediaType);

        int genreSim = cosineScore(myGenres, friendGenres);
        int directorSim = cosineDirectorScore(myDirectors, friendDirectors);
        int eraSim = cosineScore(myDecades, friendDecades);
        Integer ratingAgreement = commonRatedCount > 0
                ? (int) Math.round(100.0 * Math.max(0.0, 1.0 - (ratingDiffSum / commonRatedCount) / 9.0))
                : null;

        boolean sufficient = myFilmCount >= MIN_FILMS_EACH && friendFilmCount >= MIN_FILMS_EACH;
        Integer overallScore = null;
        String band = "INSUFFICIENT";
        if (sufficient) {
            double raw = ratingAgreement != null
                    ? 0.35 * genreSim + 0.25 * directorSim + 0.15 * eraSim + 0.25 * ratingAgreement
                    : 0.50 * genreSim + 0.30 * directorSim + 0.20 * eraSim;
            overallScore = (int) Math.max(0, Math.min(100, Math.round(raw)));
            if (overallScore >= 75) band = "HIGH";
            else if (overallScore >= 50) band = "MODERATE";
            else if (overallScore >= 25) band = "COMPLEMENTARY";
            else band = "DIVERGENT";
        }

        List<String> sharedGenres = myGenres.entrySet().stream()
                .filter(e -> friendGenres.containsKey(e.getKey()))
                .sorted(Comparator.comparingDouble((Map.Entry<String, Double> e) ->
                        Math.min(e.getValue(), friendGenres.get(e.getKey()))).reversed()
                        .thenComparing(Map.Entry::getKey))
                .limit(6)
                .map(Map.Entry::getKey)
                .toList();

        List<SharedDirector> sharedDirectors = myDirectors.values().stream()
                .filter(d -> friendDirectors.containsKey(d.directorId()))
                .sorted(Comparator.comparingDouble((DirectorWeight d) ->
                        Math.min(d.weight(), friendDirectors.get(d.directorId()).weight())).reversed()
                        .thenComparing(DirectorWeight::name))
                .limit(6)
                .map(d -> new SharedDirector(d.directorId(), d.name()))
                .toList();

        Map<String, Double> myGenreShare = normalizeShares(myGenres);
        Map<String, Double> friendGenreShare = normalizeShares(friendGenres);

        List<String> myDistinctGenres = myGenreShare.entrySet().stream()
                .filter(e -> e.getValue() - friendGenreShare.getOrDefault(e.getKey(), 0.0) > 0.03)
                .sorted(Comparator.comparingDouble((Map.Entry<String, Double> e) ->
                        e.getValue() - friendGenreShare.getOrDefault(e.getKey(), 0.0)).reversed()
                        .thenComparing(Map.Entry::getKey))
                .limit(4)
                .map(Map.Entry::getKey)
                .toList();

        List<String> friendDistinctGenres = friendGenreShare.entrySet().stream()
                .filter(e -> e.getValue() - myGenreShare.getOrDefault(e.getKey(), 0.0) > 0.03)
                .sorted(Comparator.comparingDouble((Map.Entry<String, Double> e) ->
                        e.getValue() - myGenreShare.getOrDefault(e.getKey(), 0.0)).reversed()
                        .thenComparing(Map.Entry::getKey))
                .limit(4)
                .map(Map.Entry::getKey)
                .toList();

        List<CommonFilm> commonFilms = loadCommonFilms(commonIds, myFilms, friendFilms, friendSharesRatings);

        return new CompatibilityReport(
                sufficient ? "READY" : "INSUFFICIENT",
                overallScore,
                band,
                myFilmCount,
                friendFilmCount,
                commonWatchedCount,
                commonRatedCount,
                onlyMeCount,
                onlyFriendCount,
                genreSim,
                directorSim,
                eraSim,
                ratingAgreement,
                sharedGenres,
                sharedDirectors,
                myDistinctGenres,
                friendDistinctGenres,
                commonFilms);
    }

    private Map<Long, Integer> loadUserFilmRatings(long userId, String mediaType) {
        Map<Long, Integer> map = new HashMap<>();
        jdbc.sql("""
                WITH member_films AS (
                    SELECT movie_id FROM user_movies WHERE user_id = :u AND status = 'WATCHED'
                    UNION
                    SELECT movie_id FROM movie_ratings WHERE user_id = :u
                )
                SELECT mf.movie_id, mr.half_stars
                FROM member_films mf
                JOIN movies m ON m.id = mf.movie_id AND m.media_type = :mt
                LEFT JOIN movie_ratings mr ON mr.user_id = :u AND mr.movie_id = mf.movie_id
                """)
                .param("u", userId)
                .param("mt", mediaType)
                .query(rs -> {
                    map.put(rs.getLong("movie_id"), rs.getObject("half_stars", Integer.class));
                });
        return map;
    }

    private Map<String, Double> loadFeatureWeights(long userId, String featureType, String mediaType) {
        Map<String, Double> map = new LinkedHashMap<>();
        jdbc.sql("""
                WITH member_films AS (
                    SELECT movie_id FROM user_movies WHERE user_id = :u AND status = 'WATCHED'
                    UNION
                    SELECT movie_id FROM movie_ratings WHERE user_id = :u
                )
                SELECT f.label,
                       sum(CASE WHEN mr.half_stars IS NULL THEN 1.0 ELSE 0.5 + mr.half_stars / 10.0 END) AS weight
                FROM member_films mf
                JOIN movies m ON m.id = mf.movie_id AND m.media_type = :mt
                JOIN movie_features f ON f.movie_id = mf.movie_id AND f.feature_type = :type
                LEFT JOIN movie_ratings mr ON mr.user_id = :u AND mr.movie_id = mf.movie_id
                GROUP BY f.label
                """)
                .param("u", userId)
                .param("mt", mediaType)
                .param("type", featureType)
                .query(rs -> {
                    map.put(rs.getString("label"), rs.getDouble("weight"));
                });
        return map;
    }

    private Map<Long, DirectorWeight> loadDirectorWeights(long userId, String mediaType) {
        Map<Long, DirectorWeight> map = new LinkedHashMap<>();
        jdbc.sql("""
                WITH member_films AS (
                    SELECT movie_id FROM user_movies WHERE user_id = :u AND status = 'WATCHED'
                    UNION
                    SELECT movie_id FROM movie_ratings WHERE user_id = :u
                )
                SELECT d.id, d.display_name,
                       sum(CASE WHEN mr.half_stars IS NULL THEN 1.0 ELSE 0.5 + mr.half_stars / 10.0 END) AS weight
                FROM member_films mf
                JOIN movies m ON m.id = mf.movie_id AND m.media_type = :mt
                JOIN movie_directors md ON md.movie_id = mf.movie_id
                JOIN directors d ON d.id = md.director_id
                LEFT JOIN movie_ratings mr ON mr.user_id = :u AND mr.movie_id = mf.movie_id
                GROUP BY d.id, d.display_name
                """)
                .param("u", userId)
                .param("mt", mediaType)
                .query(rs -> {
                    long id = rs.getLong("id");
                    map.put(id, new DirectorWeight(id, rs.getString("display_name"), rs.getDouble("weight")));
                });
        return map;
    }

    private Map<Integer, Double> loadDecadeWeights(long userId, String mediaType) {
        Map<Integer, Double> map = new LinkedHashMap<>();
        jdbc.sql("""
                WITH member_films AS (
                    SELECT movie_id FROM user_movies WHERE user_id = :u AND status = 'WATCHED'
                    UNION
                    SELECT movie_id FROM movie_ratings WHERE user_id = :u
                )
                SELECT (m.year / 10) * 10 AS decade, count(*) AS cnt
                FROM member_films mf
                JOIN movies m ON m.id = mf.movie_id AND m.media_type = :mt
                WHERE m.year IS NOT NULL
                GROUP BY (m.year / 10) * 10
                """)
                .param("u", userId)
                .param("mt", mediaType)
                .query(rs -> {
                    map.put(rs.getInt("decade"), rs.getDouble("cnt"));
                });
        return map;
    }

    private List<CommonFilm> loadCommonFilms(Set<Long> commonIds,
                                             Map<Long, Integer> myFilms,
                                             Map<Long, Integer> friendFilms,
                                             boolean friendSharesRatings) {
        if (commonIds.isEmpty()) return List.of();
        List<Long> sortedIds = commonIds.stream()
                .sorted(Comparator.comparingInt((Long id) -> {
                    int my = myFilms.get(id) == null ? 0 : myFilms.get(id);
                    int fr = friendFilms.get(id) == null ? 0 : friendFilms.get(id);
                    return my + fr;
                }).reversed().thenComparingLong(Long::longValue))
                .limit(12)
                .toList();

        List<CommonFilmRaw> raw = jdbc.sql("""
                SELECT m.id, m.title, m.year
                FROM movies m
                WHERE m.id IN (:ids)
                """)
                .param("ids", sortedIds)
                .query((rs, idx) -> new CommonFilmRaw(
                        rs.getLong("id"),
                        rs.getString("title"),
                        rs.getObject("year", Integer.class)))
                .list();

        Map<Long, CommonFilmRaw> byId = new HashMap<>();
        for (CommonFilmRaw r : raw) byId.put(r.id(), r);
        Map<Long, String> localized = catalog.localizedTitles(sortedIds);

        List<CommonFilm> result = new ArrayList<>();
        for (Long id : sortedIds) {
            CommonFilmRaw film = byId.get(id);
            if (film == null) continue;
            Integer myHalf = myFilms.get(id);
            Integer frHalf = friendFilms.get(id);
            boolean bothLoved = myHalf != null && frHalf != null && myHalf >= 8 && frHalf >= 8;
            result.add(new CommonFilm(
                    id,
                    localized.getOrDefault(id, film.title()),
                    film.year(),
                    toStars(myHalf),
                    friendSharesRatings ? toStars(frHalf) : null,
                    bothLoved));
        }
        return result;
    }

    private static <K> int cosineScore(Map<K, Double> a, Map<K, Double> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (var e : a.entrySet()) {
            double va = e.getValue();
            normA += va * va;
            Double vb = b.get(e.getKey());
            if (vb != null) dot += va * vb;
        }
        for (double vb : b.values()) normB += vb * vb;
        if (normA == 0.0 || normB == 0.0) return 0;
        return (int) Math.max(0, Math.min(100, Math.round(100.0 * dot / (Math.sqrt(normA) * Math.sqrt(normB)))));
    }

    private static int cosineDirectorScore(Map<Long, DirectorWeight> a, Map<Long, DirectorWeight> b) {
        Map<Long, Double> va = new HashMap<>();
        Map<Long, Double> vb = new HashMap<>();
        a.forEach((k, v) -> va.put(k, v.weight()));
        b.forEach((k, v) -> vb.put(k, v.weight()));
        return cosineScore(va, vb);
    }

    private static Map<String, Double> normalizeShares(Map<String, Double> weights) {
        double total = weights.values().stream().mapToDouble(Double::doubleValue).sum();
        if (total <= 0.0) return Map.of();
        Map<String, Double> shares = new LinkedHashMap<>();
        weights.forEach((k, v) -> shares.put(k, v / total));
        return shares;
    }

    private static BigDecimal toStars(Integer halfStars) {
        if (halfStars == null) return null;
        return BigDecimal.valueOf(halfStars).divide(BigDecimal.valueOf(2), 1, RoundingMode.HALF_UP);
    }

    private record FriendshipConsent(boolean consentLow, boolean consentHigh,
                                     String displayName, boolean hasAvatar, boolean ratingsShareVisible) {}
    private record DirectorWeight(long directorId, String name, double weight) {}
    private record CommonFilmRaw(long id, String title, Integer year) {}

    record FriendInfo(long id, String displayName, boolean hasAvatar, boolean ratingsShareVisible) {}
    record SharedDirector(long directorId, String name) {}
    record CommonFilm(long movieId, String title, Integer year,
                      BigDecimal myRating, BigDecimal friendRating, boolean bothLoved) {}

    record CompatibilityReport(
            String evidenceLevel,
            Integer overallScore,
            String band,
            int myFilmCount,
            int friendFilmCount,
            int commonWatchedCount,
            int commonRatedCount,
            int onlyMeCount,
            int onlyFriendCount,
            int genreSimilarity,
            int directorSimilarity,
            int eraSimilarity,
            Integer ratingAgreement,
            List<String> sharedGenres,
            List<SharedDirector> sharedDirectors,
            List<String> myDistinctGenres,
            List<String> friendDistinctGenres,
            List<CommonFilm> commonFilms) {}

    record CompatibilityResponse(
            FriendInfo friend,
            boolean myConsent,
            boolean friendConsent,
            boolean consentActive,
            CompatibilityReport report) {}
}
