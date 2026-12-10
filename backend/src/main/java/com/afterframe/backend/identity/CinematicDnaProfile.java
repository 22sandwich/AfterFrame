package com.afterframe.backend.identity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.afterframe.backend.catalog.CatalogQueries;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
class CinematicDnaProfile {
    private static final int MIN_FILMS_FOR_DNA = 3;
    private static final int MIN_DATED_FOR_PERIOD = 4;

    private final JdbcClient jdbc;
    private final CatalogQueries catalog;

    CinematicDnaProfile(JdbcClient jdbc, CatalogQueries catalog) {
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    ComputedProfile compute(long userId, boolean includeNotes) {
        var counts = jdbc.sql("""
                SELECT count(*) FILTER (WHERE um.status = 'WATCHED') AS watched_count,
                       count(*) FILTER (WHERE um.status = 'WATCHLIST') AS watchlist_count,
                       min(um.watched_on) FILTER (WHERE um.status = 'WATCHED') AS earliest_watched,
                       max(um.watched_on) FILTER (WHERE um.status = 'WATCHED') AS latest_watched
                FROM user_movies um
                JOIN movies m ON m.id = um.movie_id AND m.media_type = 'MOVIE'
                WHERE um.user_id = :me
                """).param("me", userId).query((rs, idx) -> new WatchCounts(
                rs.getInt("watched_count"),
                rs.getInt("watchlist_count"),
                rs.getObject("earliest_watched", LocalDate.class),
                rs.getObject("latest_watched", LocalDate.class))).single();

        var ratingSummary = jdbc.sql("""
                SELECT count(*) AS rated_count, avg(mr.half_stars) AS avg_half
                FROM movie_ratings mr
                JOIN movies m ON m.id = mr.movie_id AND m.media_type = 'MOVIE'
                WHERE mr.user_id = :me
                """).param("me", userId).query((rs, idx) -> {
            BigDecimal avgHalf = rs.getBigDecimal("avg_half");
            BigDecimal avgStars = avgHalf == null ? null
                    : avgHalf.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
            return new RatingStats(rs.getInt("rated_count"), avgStars);
        }).single();

        int evidenceBase = Math.max(counts.watchedCount(), ratingSummary.ratedCount());
        String evidenceLevel = evidenceBase == 0 ? "EMPTY"
                : evidenceBase < MIN_FILMS_FOR_DNA ? "INSUFFICIENT" : "READY";

        List<FeatureStat> topGenres = loadTopFeatures(userId, "GENRE", 6);
        List<FeatureStat> topCountries = loadTopFeatures(userId, "COUNTRY", 5);
        List<FeatureStat> topLanguages = loadTopFeatures(userId, "LANGUAGE", 5);
        List<DirectorStat> topDirectors = loadTopDirectors(userId);
        List<DecadeStat> decades = loadDecades(userId);
        List<RatingBucket> ratingDistribution = loadRatingDistribution(userId);
        List<TopFilm> topFilms = loadTopFilms(userId);
        DimensionResult dimResult = computeDimensions(userId, evidenceLevel);
        PeriodComparison periodComparison = computePeriodComparison(userId);
        List<NoteExcerpt> noteExcerpts = includeNotes ? loadNoteExcerpts(userId) : List.of();

        String profileHash = computeHash(
                counts, ratingSummary, topGenres, topCountries, topLanguages,
                topDirectors, decades, topFilms, periodComparison, includeNotes, noteExcerpts);

        return new ComputedProfile(
                counts.watchedCount(),
                ratingSummary.ratedCount(),
                counts.watchlistCount(),
                ratingSummary.averageRating(),
                counts.earliestWatched(),
                counts.latestWatched(),
                evidenceLevel,
                topGenres,
                topCountries,
                topLanguages,
                topDirectors,
                decades,
                ratingDistribution,
                topFilms,
                dimResult.sufficient(),
                dimResult.dimensions(),
                periodComparison,
                noteExcerpts,
                profileHash);
    }

    private List<FeatureStat> loadTopFeatures(long userId, String type, int limit) {
        return jdbc.sql("""
                WITH member_films AS (
                    SELECT movie_id FROM user_movies WHERE user_id = :me AND status = 'WATCHED'
                    UNION
                    SELECT movie_id FROM movie_ratings WHERE user_id = :me
                )
                SELECT mf.label,
                       count(DISTINCT mf.movie_id) AS film_count,
                       avg(mr.half_stars) AS avg_half
                FROM member_films f
                JOIN movies m ON m.id = f.movie_id AND m.media_type = 'MOVIE'
                JOIN movie_features mf ON mf.movie_id = f.movie_id AND mf.feature_type = :type
                LEFT JOIN movie_ratings mr ON mr.user_id = :me AND mr.movie_id = f.movie_id
                GROUP BY mf.label
                ORDER BY film_count DESC, avg(mr.half_stars) DESC NULLS LAST, mf.label ASC
                LIMIT :limit
                """)
                .param("me", userId).param("type", type).param("limit", limit)
                .query((rs, idx) -> new FeatureStat(
                        rs.getString("label"),
                        rs.getInt("film_count"),
                        toStars(rs.getBigDecimal("avg_half"))))
                .list();
    }

    private List<DirectorStat> loadTopDirectors(long userId) {
        return jdbc.sql("""
                SELECT d.id, d.display_name,
                       count(DISTINCT mr.movie_id) AS rated_count,
                       avg(mr.half_stars) AS avg_half
                FROM movie_ratings mr
                JOIN movies m ON m.id = mr.movie_id AND m.media_type = 'MOVIE'
                JOIN movie_directors md ON md.movie_id = mr.movie_id
                JOIN directors d ON d.id = md.director_id
                WHERE mr.user_id = :me
                GROUP BY d.id, d.display_name
                ORDER BY avg(mr.half_stars) DESC, rated_count DESC, d.display_name ASC
                LIMIT 5
                """)
                .param("me", userId)
                .query((rs, idx) -> new DirectorStat(
                        rs.getLong("id"),
                        rs.getString("display_name"),
                        rs.getInt("rated_count"),
                        toStars(rs.getBigDecimal("avg_half"))))
                .list();
    }

    private List<DecadeStat> loadDecades(long userId) {
        return jdbc.sql("""
                WITH member_films AS (
                    SELECT movie_id FROM user_movies WHERE user_id = :me AND status = 'WATCHED'
                    UNION
                    SELECT movie_id FROM movie_ratings WHERE user_id = :me
                )
                SELECT (m.year / 10) * 10 AS decade,
                       count(*) AS film_count,
                       avg(mr.half_stars) AS avg_half
                FROM member_films f
                JOIN movies m ON m.id = f.movie_id AND m.media_type = 'MOVIE'
                LEFT JOIN movie_ratings mr ON mr.user_id = :me AND mr.movie_id = f.movie_id
                WHERE m.year IS NOT NULL
                GROUP BY (m.year / 10) * 10
                ORDER BY decade ASC
                """)
                .param("me", userId)
                .query((rs, idx) -> new DecadeStat(
                        rs.getInt("decade"),
                        rs.getInt("film_count"),
                        toStars(rs.getBigDecimal("avg_half"))))
                .list();
    }

    private List<RatingBucket> loadRatingDistribution(long userId) {
        var rows = jdbc.sql("""
                SELECT mr.half_stars, count(*) AS cnt
                FROM movie_ratings mr
                JOIN movies m ON m.id = mr.movie_id AND m.media_type = 'MOVIE'
                WHERE mr.user_id = :me
                GROUP BY mr.half_stars
                ORDER BY mr.half_stars ASC
                """).param("me", userId).query((rs, idx) -> Map.entry(rs.getInt("half_stars"), rs.getInt("cnt"))).list();
        Map<Integer, Integer> byHalf = new LinkedHashMap<>();
        for (int h = 1; h <= 10; h++) byHalf.put(h, 0);
        for (var e : rows) byHalf.put(e.getKey(), e.getValue());
        List<RatingBucket> out = new ArrayList<>();
        for (var e : byHalf.entrySet()) {
            BigDecimal stars = BigDecimal.valueOf(e.getKey()).divide(BigDecimal.valueOf(2), 1, RoundingMode.UNNECESSARY);
            out.add(new RatingBucket(stars, e.getValue()));
        }
        return List.copyOf(out);
    }

    private List<TopFilm> loadTopFilms(long userId) {
        var raw = jdbc.sql("""
                SELECT m.id, m.title, m.year, mr.half_stars
                FROM movie_ratings mr
                JOIN movies m ON m.id = mr.movie_id AND m.media_type = 'MOVIE'
                WHERE mr.user_id = :me
                ORDER BY mr.half_stars DESC, m.year DESC NULLS LAST, m.id ASC
                LIMIT 8
                """).param("me", userId).query((rs, idx) -> new TopFilm(
                rs.getLong("id"),
                rs.getString("title"),
                rs.getObject("year", Integer.class),
                toStars(rs.getBigDecimal("half_stars")))).list();
        var localized = catalog.localizedTitles(raw.stream().map(TopFilm::movieId).toList());
        if (localized.isEmpty()) return raw;
        return raw.stream()
                .map(f -> new TopFilm(f.movieId(), localized.getOrDefault(f.movieId(), f.title()), f.year(), f.rating()))
                .toList();
    }

    private DimensionResult computeDimensions(long userId, String evidenceLevel) {
        if (!"READY".equals(evidenceLevel)) {
            return new DimensionResult(false, List.of());
        }
        var filmFeatures = jdbc.sql("""
                WITH member_films AS (
                    SELECT movie_id FROM user_movies WHERE user_id = :me AND status = 'WATCHED'
                    UNION
                    SELECT movie_id FROM movie_ratings WHERE user_id = :me
                )
                SELECT f.movie_id, m.year, coalesce(mr.half_stars, 7) AS weight,
                       mf.feature_type, lower(mf.label) AS label
                FROM member_films f
                JOIN movies m ON m.id = f.movie_id AND m.media_type = 'MOVIE'
                LEFT JOIN movie_ratings mr ON mr.user_id = :me AND mr.movie_id = f.movie_id
                LEFT JOIN movie_features mf ON mf.movie_id = f.movie_id
                    AND mf.feature_type IN ('GENRE', 'LANGUAGE')
                """).param("me", userId).query((rs, idx) -> new FilmSignalRow(
                rs.getLong("movie_id"),
                rs.getObject("year", Integer.class),
                rs.getInt("weight"),
                rs.getString("feature_type"),
                rs.getString("label"))).list();

        Map<Long, List<FilmSignalRow>> byMovie = filmFeatures.stream()
                .collect(Collectors.groupingBy(FilmSignalRow::movieId));
        if (byMovie.size() < MIN_FILMS_FOR_DNA) {
            return new DimensionResult(false, List.of());
        }

        record AxisAccumulator(double weightedHits, int matchedMovies) {}
        String[] keys = {"narrative", "visual", "suspense", "realism", "speculative", "worldClassic"};
        double[] weights = new double[keys.length];
        int[] counts = new int[keys.length];
        double totalWeight = 0.0;
        int moviesWithAnySignal = 0;

        for (var entry : byMovie.entrySet()) {
            List<FilmSignalRow> rows = entry.getValue();
            int w = rows.getFirst().weight();
            Integer year = rows.getFirst().year();
            double filmWeight = Math.max(0.25, w / 10.0);
            totalWeight += filmWeight;

            boolean[] hit = new boolean[keys.length];
            for (FilmSignalRow r : rows) {
                if (r.label() == null) continue;
                String lbl = r.label();
                if ("GENRE".equals(r.featureType())) {
                    if (matchesAny(lbl, "drama", "biograph", "histor", "melodrama", "romance", "coming-of-age", "family")) {
                        hit[0] = true;
                    }
                    if (matchesAny(lbl, "art", "experimental", "surreal", "animation", "musical", "poetic", "avant-garde", "fantasy")) {
                        hit[1] = true;
                    }
                    if (matchesAny(lbl, "thriller", "mystery", "crime", "noir", "horror", "suspense", "detective", "neo-noir")) {
                        hit[2] = true;
                    }
                    if (matchesAny(lbl, "documentary", "social", "war", "neoreal", "slice of life", "political", "docudrama")) {
                        hit[3] = true;
                    }
                    if (matchesAny(lbl, "science fiction", "sci-fi", "fantasy", "action", "adventure", "superhero", "dystopian")) {
                        hit[4] = true;
                    }
                } else if ("LANGUAGE".equals(r.featureType())) {
                    if (!lbl.contains("english")) {
                        hit[5] = true;
                    }
                }
            }
            if (year != null && year < 2000) {
                hit[5] = true;
            }
            boolean any = false;
            for (int i = 0; i < keys.length; i++) {
                if (hit[i]) {
                    weights[i] += filmWeight;
                    counts[i]++;
                    any = true;
                }
            }
            if (any) moviesWithAnySignal++;
        }

        if (moviesWithAnySignal < MIN_FILMS_FOR_DNA || totalWeight <= 0) {
            return new DimensionResult(false, List.of());
        }

        List<TasteDimension> dims = new ArrayList<>();
        for (int i = 0; i < keys.length; i++) {
            int score = (int) Math.round(Math.min(100.0, (weights[i] / totalWeight) * 100.0));
            dims.add(new TasteDimension(keys[i], score, counts[i]));
        }
        return new DimensionResult(true, List.copyOf(dims));
    }

    private PeriodComparison computePeriodComparison(long userId) {
        var dated = jdbc.sql("""
                SELECT um.movie_id, um.watched_on, m.year, mr.half_stars
                FROM user_movies um
                JOIN movies m ON m.id = um.movie_id AND m.media_type = 'MOVIE'
                LEFT JOIN movie_ratings mr ON mr.user_id = :me AND mr.movie_id = um.movie_id
                WHERE um.user_id = :me AND um.status = 'WATCHED' AND um.watched_on IS NOT NULL
                ORDER BY um.watched_on ASC, um.movie_id ASC
                """).param("me", userId).query((rs, idx) -> new DatedWatch(
                rs.getLong("movie_id"),
                rs.getObject("watched_on", LocalDate.class),
                rs.getObject("year", Integer.class),
                rs.getObject("half_stars", Integer.class))).list();

        if (dated.size() < MIN_DATED_FOR_PERIOD) return null;
        LocalDate first = dated.getFirst().watchedOn();
        LocalDate last = dated.getLast().watchedOn();
        if (first.plusDays(30).isAfter(last)) return null;

        int mid = dated.size() / 2;
        List<DatedWatch> earlier = dated.subList(0, mid);
        List<DatedWatch> recent = dated.subList(mid, dated.size());
        return new PeriodComparison(summarizePeriod(earlier), summarizePeriod(recent));
    }

    private PeriodSummary summarizePeriod(List<DatedWatch> items) {
        LocalDate from = items.getFirst().watchedOn();
        LocalDate to = items.getLast().watchedOn();
        List<Integer> halfStars = items.stream().map(DatedWatch::halfStars).filter(v -> v != null).toList();
        BigDecimal avgRating = halfStars.isEmpty() ? null
                : BigDecimal.valueOf(halfStars.stream().mapToInt(Integer::intValue).average().orElse(0.0) / 2.0)
                        .setScale(2, RoundingMode.HALF_UP);
        List<Integer> years = items.stream().map(DatedWatch::releaseYear).filter(v -> v != null).toList();
        Integer avgReleaseYear = years.isEmpty() ? null
                : (int) Math.round(years.stream().mapToInt(Integer::intValue).average().orElse(0.0));
        Set<Long> movieIds = items.stream().map(DatedWatch::movieId).collect(Collectors.toSet());
        String topGenre = movieIds.isEmpty() ? null : jdbc.sql("""
                SELECT label FROM movie_features
                WHERE feature_type = 'GENRE' AND movie_id IN (:ids)
                GROUP BY label
                ORDER BY count(*) DESC, label ASC
                LIMIT 1
                """).param("ids", movieIds).query(String.class).optional().orElse(null);
        return new PeriodSummary(from, to, items.size(), avgRating, avgReleaseYear, topGenre);
    }

    private List<NoteExcerpt> loadNoteExcerpts(long userId) {
        return jdbc.sql("""
                SELECT m.title, r.body
                FROM reviews r
                JOIN movies m ON m.id = r.movie_id AND m.media_type = 'MOVIE'
                LEFT JOIN movie_ratings mr ON mr.user_id = r.user_id AND mr.movie_id = r.movie_id
                WHERE r.user_id = :me
                ORDER BY mr.half_stars DESC NULLS LAST, r.movie_id DESC
                LIMIT 5
                """).param("me", userId).query((rs, idx) -> {
            String body = rs.getString("body").strip();
            if (body.length() > 160) body = body.substring(0, 159).strip() + "…";
            return new NoteExcerpt(rs.getString("title"), body);
        }).list();
    }

    private static boolean matchesAny(String label, String... terms) {
        for (String term : terms) {
            if (label.contains(term)) return true;
        }
        return false;
    }

    private static BigDecimal toStars(BigDecimal avgHalf) {
        if (avgHalf == null) return null;
        return avgHalf.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
    }

    private static String computeHash(WatchCounts counts, RatingStats ratingStats,
                                      List<FeatureStat> genres, List<FeatureStat> countries,
                                      List<FeatureStat> languages, List<DirectorStat> directors,
                                      List<DecadeStat> decades, List<TopFilm> topFilms,
                                      PeriodComparison period, boolean includeNotes,
                                      List<NoteExcerpt> notes) {
        var sb = new StringBuilder();
        sb.append("v1|w=").append(counts.watchedCount())
                .append("|r=").append(ratingStats.ratedCount())
                .append("|avg=").append(ratingStats.averageRating())
                .append("|notes=").append(includeNotes);
        for (var g : genres) sb.append("|g:").append(g.label()).append('=').append(g.count());
        for (var c : countries) sb.append("|c:").append(c.label()).append('=').append(c.count());
        for (var l : languages) sb.append("|l:").append(l.label()).append('=').append(l.count());
        for (var d : directors) sb.append("|d:").append(d.directorId()).append('=').append(d.avgRating());
        for (var dec : decades) sb.append("|y:").append(dec.decade()).append('=').append(dec.count());
        for (var f : topFilms) sb.append("|f:").append(f.movieId()).append('=').append(f.rating());
        if (period != null) {
            sb.append("|p:").append(period.earlier().from()).append('-').append(period.recent().to())
                    .append(':').append(period.earlier().topGenre()).append('>').append(period.recent().topGenre());
        }
        if (includeNotes) {
            notes.stream().sorted(Comparator.comparing(NoteExcerpt::movieTitle))
                    .forEach(n -> sb.append("|n:").append(n.movieTitle()).append(':').append(n.excerpt()));
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record WatchCounts(int watchedCount, int watchlistCount, LocalDate earliestWatched, LocalDate latestWatched) {}
    private record RatingStats(int ratedCount, BigDecimal averageRating) {}
    private record FilmSignalRow(long movieId, Integer year, int weight, String featureType, String label) {}
    private record DatedWatch(long movieId, LocalDate watchedOn, Integer releaseYear, Integer halfStars) {}
    private record DimensionResult(boolean sufficient, List<TasteDimension> dimensions) {}

    record FeatureStat(String label, int count, BigDecimal avgRating) {}
    record DirectorStat(long directorId, String name, int ratedCount, BigDecimal avgRating) {}
    record DecadeStat(int decade, int count, BigDecimal avgRating) {}
    record RatingBucket(BigDecimal stars, int count) {}
    record TopFilm(long movieId, String title, Integer year, BigDecimal rating) {}
    record TasteDimension(String key, int score, int matchedCount) {}
    record PeriodSummary(LocalDate from, LocalDate to, int count, BigDecimal avgRating,
                         Integer avgReleaseYear, String topGenre) {}
    record PeriodComparison(PeriodSummary earlier, PeriodSummary recent) {}
    record NoteExcerpt(String movieTitle, String excerpt) {}

    record ComputedProfile(
            int watchedCount,
            int ratedCount,
            int watchlistCount,
            BigDecimal averageRating,
            LocalDate earliestWatchedOn,
            LocalDate latestWatchedOn,
            String evidenceLevel,
            List<FeatureStat> topGenres,
            List<FeatureStat> topCountries,
            List<FeatureStat> topLanguages,
            List<DirectorStat> topDirectors,
            List<DecadeStat> decades,
            List<RatingBucket> ratingDistribution,
            List<TopFilm> topFilms,
            boolean dimensionsSufficient,
            List<TasteDimension> dimensions,
            PeriodComparison periodComparison,
            List<NoteExcerpt> noteExcerpts,
            String profileHash) {}
}
