package com.afterframe.backend.catalog;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("tmdb-series-import")
class TmdbSeriesImport implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(TmdbSeriesImport.class);
    private static final String DEFAULT_BASE_URL = "https://api.themoviedb.org";
    private static final Pattern IMDB_ID = Pattern.compile("^tt[0-9]+$");
    private static final Pattern POSTER_PATH = Pattern.compile("^/[A-Za-z0-9._-]+$");
    private static final int DEFAULT_TV_TARGET = 28_000;
    private static final int DEFAULT_ANIME_TARGET = 14_000;
    private static final int DEFAULT_DOC_TARGET = 8_000;
    private static final int DEFAULT_CONCURRENCY = 8;
    private static final int MAX_RETRIES = 4;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Environment environment;
    private final JsonMapper json = JsonMapper.builder().build();

    TmdbSeriesImport(JdbcTemplate jdbc, TransactionTemplate tx, Environment environment) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!environment.matchesProfiles("local-db")) {
            throw new IllegalArgumentException("Enable local-db with the tmdb-series-import profile.");
        }
        Auth auth = resolveAuth();
        String baseUrl = parseBaseUrl(args);
        int tvTarget = parseIntOption(args, "tv-target", DEFAULT_TV_TARGET, 0, 100_000);
        int animeTarget = parseIntOption(args, "anime-target", DEFAULT_ANIME_TARGET, 0, 100_000);
        int docTarget = parseIntOption(args, "doc-target", DEFAULT_DOC_TARGET, 0, 100_000);
        int concurrency = parseIntOption(args, "concurrency", DEFAULT_CONCURRENCY, 1, 16);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(12))
                .build();

        Set<Integer> seenTmdbIds = ConcurrentHashMap.newKeySet();
        seenTmdbIds.addAll(jdbc.queryForList(
                "SELECT tmdb_tv_id FROM series_details WHERE tmdb_tv_id IS NOT NULL", Integer.class));
        LOG.info("Loaded {} already-imported TMDB TV IDs (resumable).", seenTmdbIds.size());

        importCategory(client, auth, baseUrl, "ANIME", animeTarget, "&with_genres=16", seenTmdbIds, concurrency);
        importCategory(client, auth, baseUrl, "DOCUMENTARY", docTarget, "&with_genres=99&without_genres=16", seenTmdbIds, concurrency);
        importCategory(client, auth, baseUrl, "TV_SERIES", tvTarget, "&without_genres=16,99", seenTmdbIds, concurrency);

        LOG.info("TMDB 50k series/anime/documentary import finished.");
    }

    private void importCategory(HttpClient client, Auth auth, String baseUrl, String mediaType,
                                int targetTotal, String genreFilter, Set<Integer> seenTmdbIds,
                                int concurrency) throws Exception {
        Integer existingCount = jdbc.queryForObject(
                "SELECT count(*) FROM movies WHERE media_type = ?", Integer.class, mediaType);
        int alreadyHave = existingCount == null ? 0 : existingCount;
        int remaining = Math.max(0, targetTotal - alreadyHave);
        LOG.info("[{}] Existing: {}, target: {}, remaining to import: {}", mediaType, alreadyHave, targetTotal, remaining);
        if (remaining == 0) return;

        List<Integer> discoveredIds = discoverTmdbIds(client, auth, baseUrl, mediaType, genreFilter, remaining, seenTmdbIds);
        LOG.info("[{}] Discovered {} new TMDB TV IDs to enrich & save.", mediaType, discoveredIds.size());
        if (discoveredIds.isEmpty()) return;

        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        AtomicInteger saved = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        try {
            int chunkSize = 250;
            for (int start = 0; start < discoveredIds.size(); start += chunkSize) {
                int end = Math.min(discoveredIds.size(), start + chunkSize);
                List<Integer> chunk = discoveredIds.subList(start, end);
                List<Future<ShowPayload>> futures = new ArrayList<>(chunk.size());
                for (Integer tmdbId : chunk) {
                    futures.add(pool.submit(() -> fetchShowDetail(client, auth, baseUrl, tmdbId, mediaType)));
                }
                for (Future<ShowPayload> f : futures) {
                    try {
                        ShowPayload payload = f.get();
                        if (payload != null) {
                            persistShow(payload);
                            saved.incrementAndGet();
                        } else {
                            failed.incrementAndGet();
                        }
                    } catch (ExecutionException e) {
                        if (failed.incrementAndGet() <= 5) {
                            LOG.warn("[{}] Failed to fetch/persist show: {}", mediaType, e.getCause() == null ? e.getMessage() : e.getCause().getMessage());
                        }
                    } catch (RuntimeException e) {
                        if (failed.incrementAndGet() <= 5) {
                            LOG.warn("[{}] Failed to persist show: {}", mediaType, e.getMessage());
                        }
                    }
                }
                LOG.info("[{}] Progress: {}/{} saved ({} failed).",
                        mediaType, saved.get(), discoveredIds.size(), failed.get());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private List<Integer> discoverTmdbIds(HttpClient client, Auth auth, String baseUrl, String mediaType,
                                          String genreFilter, int needed, Set<Integer> seenTmdbIds) throws Exception {
        List<Integer> collected = new ArrayList<>(needed);
        // Slice by year from 2026 down to 1950 so we never hit TMDB's 500-page / 10,000-item cap per query.
        List<int[]> windows = new ArrayList<>();
        for (int year = 2026; year >= 1985; year--) {
            windows.add(new int[] { year, year });
        }
        windows.add(new int[] { 1970, 1984 });
        windows.add(new int[] { 1950, 1969 });
        windows.add(new int[] { 1900, 1949 });

        for (int[] win : windows) {
            if (collected.size() >= needed) break;
            String gte = win[0] + "-01-01";
            String lte = win[1] + "-12-31";
            int totalPages = 1;
            for (int page = 1; page <= Math.min(totalPages, 500) && collected.size() < needed; page++) {
                String url = baseUrl + "/3/discover/tv?sort_by=vote_count.desc&include_adult=false"
                        + "&first_air_date.gte=" + gte + "&first_air_date.lte=" + lte
                        + genreFilter + "&page=" + page;
                JsonNode root = getJson(client, auth, url);
                if (root == null) break;
                if (page == 1) {
                    totalPages = Math.min(500, root.path("total_pages").asInt(1));
                }
                JsonNode results = root.path("results");
                if (!results.isArray() || results.isEmpty()) break;
                for (JsonNode item : results) {
                    if (collected.size() >= needed) break;
                    int id = item.path("id").asInt(-1);
                    String name = item.path("name").asString("").strip();
                    if (id > 0 && !name.isEmpty() && seenTmdbIds.add(id)) {
                        collected.add(id);
                    }
                }
            }
            if (collected.size() % 1000 < 40 || collected.size() >= needed) {
                LOG.info("[{}] Discovery through {}-{}: {}/{} IDs queued.",
                        mediaType, win[0], win[1], collected.size(), needed);
            }
        }
        return collected;
    }

    private ShowPayload fetchShowDetail(HttpClient client, Auth auth, String baseUrl, int tmdbId, String mediaType) {
        String url = baseUrl + "/3/tv/" + tmdbId + "?append_to_response=translations,external_ids";
        JsonNode root = getJson(client, auth, url);
        if (root == null || !root.isObject()) return null;

        String title = root.path("name").asString("").strip();
        if (title.isEmpty()) return null;
        String originalTitle = root.path("original_name").asString("").strip();
        if (originalTitle.isEmpty()) originalTitle = null;

        Integer startYear = parseYear(root.path("first_air_date").asString(""));
        Integer endYear = parseYear(root.path("last_air_date").asString(""));
        String seriesStatus = mapSeriesStatus(root.path("status").asString(""));
        int seasonCount = Math.max(0, root.path("number_of_seasons").asInt(0));
        int episodeCount = Math.max(0, root.path("number_of_episodes").asInt(0));

        Integer runtime = null;
        JsonNode runtimes = root.path("episode_run_time");
        if (runtimes.isArray() && !runtimes.isEmpty()) {
            int first = runtimes.get(0).asInt(0);
            if (first > 0) runtime = first;
        }

        String posterPath = root.path("poster_path").asString("").strip();
        if (!POSTER_PATH.matcher(posterPath).matches()) posterPath = null;

        String imdbId = root.path("external_ids").path("imdb_id").asString("").strip();
        if (!IMDB_ID.matcher(imdbId).matches()) imdbId = null;

        BigDecimal voteAvg = null;
        int voteCount = Math.max(0, root.path("vote_count").asInt(0));
        if (root.has("vote_average") && root.get("vote_average").isNumber()) {
            double v = root.get("vote_average").asDouble(0.0);
            if (v > 0.0 && v <= 10.0) {
                voteAvg = BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP);
            }
        }

        List<SeasonPayload> seasons = new ArrayList<>();
        JsonNode seasonsNode = root.path("seasons");
        if (seasonsNode.isArray()) {
            for (JsonNode s : seasonsNode) {
                int sNum = s.path("season_number").asInt(-1);
                if (sNum < 0) continue;
                String sTitle = s.path("name").asString("").strip();
                if (sTitle.isEmpty()) sTitle = null;
                Integer airYear = parseYear(s.path("air_date").asString(""));
                int epCount = Math.max(0, s.path("episode_count").asInt(0));
                String sPoster = s.path("poster_path").asString("").strip();
                if (!POSTER_PATH.matcher(sPoster).matches()) sPoster = null;
                seasons.add(new SeasonPayload(sNum, sTitle, airYear, epCount, sPoster));
            }
        }

        Map<String, String> localizedTitles = new LinkedHashMap<>();
        JsonNode translations = root.path("translations").path("translations");
        if (translations.isArray()) {
            for (JsonNode tr : translations) {
                String iso639 = tr.path("iso_639_1").asString("").toLowerCase(Locale.ROOT);
                String iso3166 = tr.path("iso_3166_1").asString("").toLowerCase(Locale.ROOT);
                String translatedName = tr.path("data").path("name").asString("").strip();
                if (translatedName.isEmpty()) continue;
                if ("zh".equals(iso639)) {
                    String tag = "cn".equals(iso3166) ? "zh-cn" : "tw".equals(iso3166) ? "zh-tw" : "zh";
                    localizedTitles.putIfAbsent(tag, translatedName);
                } else if ("es".equals(iso639)) {
                    String tag = "mx".equals(iso3166) ? "es-mx" : "es";
                    localizedTitles.putIfAbsent(tag, translatedName);
                } else if ("ja".equals(iso639)) {
                    localizedTitles.putIfAbsent("ja", translatedName);
                }
            }
        }

        Set<String> creators = new LinkedHashSet<>();
        JsonNode createdBy = root.path("created_by");
        if (createdBy.isArray()) {
            for (JsonNode c : createdBy) {
                String cName = c.path("name").asString("").strip();
                if (!cName.isEmpty() && creators.size() < 4) {
                    creators.add(cName);
                }
            }
        }

        return new ShowPayload(
                tmdbId, mediaType, title, originalTitle, startYear, endYear,
                seriesStatus, seasonCount, episodeCount, runtime, posterPath,
                imdbId, voteAvg, voteCount, seasons, localizedTitles, List.copyOf(creators));
    }

    private void persistShow(ShowPayload show) {
        tx.executeWithoutResult(status -> {
            Boolean exists = jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM series_details WHERE tmdb_tv_id = ?)",
                    Boolean.class, show.tmdbId());
            if (Boolean.TRUE.equals(exists)) return;

            Long movieId = jdbc.queryForObject("""
                    INSERT INTO movies (title, original_title, year, runtime_minutes, media_type)
                    VALUES (?, ?, ?, ?, ?)
                    RETURNING id
                    """,
                    Long.class,
                    show.title(), show.originalTitle(), show.startYear(), show.runtime(), show.mediaType());
            if (movieId == null) return;

            jdbc.update("""
                    INSERT INTO series_details (movie_id, tmdb_tv_id, end_year, series_status, season_count, episode_count)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (tmdb_tv_id) DO NOTHING
                    """,
                    ps -> {
                        ps.setLong(1, movieId);
                        ps.setInt(2, show.tmdbId());
                        if (show.endYear() == null) ps.setNull(3, Types.INTEGER); else ps.setInt(3, show.endYear());
                        if (show.seriesStatus() == null) ps.setNull(4, Types.VARCHAR); else ps.setString(4, show.seriesStatus());
                        ps.setInt(5, show.seasonCount());
                        ps.setInt(6, show.episodeCount());
                    });

            for (SeasonPayload s : show.seasons()) {
                jdbc.update("""
                        INSERT INTO series_seasons (movie_id, season_number, title, air_year, episode_count, poster_path)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (movie_id, season_number) DO NOTHING
                        """,
                        ps -> {
                            ps.setLong(1, movieId);
                            ps.setInt(2, s.seasonNumber());
                            if (s.title() == null) ps.setNull(3, Types.VARCHAR); else ps.setString(3, s.title());
                            if (s.airYear() == null) ps.setNull(4, Types.INTEGER); else ps.setInt(4, s.airYear());
                            ps.setInt(5, s.episodeCount());
                            if (s.posterPath() == null) ps.setNull(6, Types.VARCHAR); else ps.setString(6, s.posterPath());
                        });
            }

            if (show.posterPath() != null) {
                jdbc.update("""
                        INSERT INTO movie_posters (movie_id, provider, tmdb_id, poster_path)
                        VALUES (?, 'tmdb', ?, ?)
                        ON CONFLICT (movie_id) DO NOTHING
                        """, movieId, (long) show.tmdbId(), show.posterPath());
            }

            for (var entry : show.localizedTitles().entrySet()) {
                jdbc.update("""
                        INSERT INTO movie_title_variants (movie_id, language_tag, title)
                        VALUES (?, ?, ?)
                        ON CONFLICT (movie_id, language_tag, title) DO NOTHING
                        """, movieId, entry.getKey(), entry.getValue());
            }

            jdbc.update("""
                    INSERT INTO movie_external_ids (movie_id, provider, external_id)
                    VALUES (?, 'tmdb_tv', ?)
                    ON CONFLICT (provider, external_id) DO NOTHING
                    """, movieId, String.valueOf(show.tmdbId()));

            if (show.imdbId() != null) {
                jdbc.update("""
                        INSERT INTO movie_external_ids (movie_id, provider, external_id)
                        VALUES (?, 'imdb', ?)
                        ON CONFLICT (provider, external_id) DO NOTHING
                        """, movieId, show.imdbId());

                if (show.voteAverage() != null && show.voteCount() > 0) {
                    jdbc.update("""
                            INSERT INTO movie_imdb_ratings (movie_id, imdb_id, average_rating, num_votes)
                            VALUES (?, ?, ?, ?)
                            ON CONFLICT (movie_id) DO NOTHING
                            """, movieId, show.imdbId(), show.voteAverage(), show.voteCount());
                }
            }

            for (String creatorName : show.creators()) {
                List<Long> existingDirs = jdbc.queryForList(
                        "SELECT id FROM directors WHERE lower(display_name) = lower(?) LIMIT 1",
                        Long.class, creatorName);
                Long dirId = existingDirs.isEmpty()
                        ? jdbc.queryForObject("INSERT INTO directors (display_name) VALUES (?) RETURNING id", Long.class, creatorName)
                        : existingDirs.getFirst();
                if (dirId != null) {
                    jdbc.update("""
                            INSERT INTO movie_directors (movie_id, director_id)
                            VALUES (?, ?)
                            ON CONFLICT (movie_id, director_id) DO NOTHING
                            """, movieId, dirId);
                }
            }
        });
    }

    private JsonNode getJson(HttpClient client, Auth auth, String url) {
        String fullUrl = auth.isBearer() ? url
                : url + (url.contains("?") ? "&" : "?") + "api_key=" + URLEncoder.encode(auth.secret(), StandardCharsets.UTF_8);
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(fullUrl))
                        .timeout(Duration.ofSeconds(15))
                        .header("Accept", "application/json")
                        .GET();
                if (auth.isBearer()) {
                    req.header("Authorization", "Bearer " + auth.secret());
                }
                HttpResponse<String> resp = client.send(req.build(), HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200) {
                    return json.readTree(resp.body());
                }
                if (resp.statusCode() == 429 || resp.statusCode() >= 500) {
                    Thread.sleep(400L * attempt * attempt);
                    continue;
                }
                if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                    throw new IllegalStateException("TMDB rejected credentials with HTTP " + resp.statusCode()
                            + ". Check your TMDB Read Access Token or API Key.");
                }
                return null;
            } catch (IOException | InterruptedException e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                try {
                    Thread.sleep(400L * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        return null;
    }

    private Auth resolveAuth() {
        String token = firstNonBlank(
                environment.getProperty("afterframe.tmdb.access-token"),
                System.getenv("AFTERFRAME_TMDB_ACCESS_TOKEN"));
        if (token != null) {
            boolean looksLikeBearer = token.contains(".") || token.length() > 40;
            return new Auth(looksLikeBearer, token);
        }
        String apiKey = firstNonBlank(
                environment.getProperty("afterframe.tmdb.api-key"),
                System.getenv("AFTERFRAME_TMDB_API_KEY"));
        if (apiKey != null) return new Auth(false, apiKey);
        throw new IllegalStateException("Set AFTERFRAME_TMDB_ACCESS_TOKEN or AFTERFRAME_TMDB_API_KEY.");
    }

    private static String parseBaseUrl(ApplicationArguments args) {
        if (args.containsOption("base-url")) {
            List<String> values = args.getOptionValues("base-url");
            if (values != null && !values.isEmpty() && !values.getFirst().isBlank()) {
                return values.getFirst().strip().replaceAll("/+$", "");
            }
        }
        return DEFAULT_BASE_URL;
    }

    private static int parseIntOption(ApplicationArguments args, String name, int fallback, int min, int max) {
        if (!args.containsOption(name)) return fallback;
        List<String> values = args.getOptionValues(name);
        if (values == null || values.isEmpty()) return fallback;
        int parsed = Integer.parseInt(values.getFirst().strip());
        return Math.max(min, Math.min(max, parsed));
    }

    private static Integer parseYear(String date) {
        if (date == null || date.length() < 4) return null;
        try {
            int y = Integer.parseInt(date.substring(0, 4));
            return y > 0 ? y : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String mapSeriesStatus(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "returning series" -> "RETURNING";
            case "ended" -> "ENDED";
            case "canceled", "cancelled" -> "CANCELED";
            case "in production" -> "IN_PRODUCTION";
            case "planned" -> "PLANNED";
            default -> null;
        };
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.strip();
        }
        return null;
    }

    private record Auth(boolean isBearer, String secret) {}
    private record SeasonPayload(int seasonNumber, String title, Integer airYear, int episodeCount, String posterPath) {}
    private record ShowPayload(
            int tmdbId, String mediaType, String title, String originalTitle,
            Integer startYear, Integer endYear, String seriesStatus,
            int seasonCount, int episodeCount, Integer runtime, String posterPath,
            String imdbId, BigDecimal voteAverage, int voteCount,
            List<SeasonPayload> seasons, Map<String, String> localizedTitles, List<String> creators) {}
}
