package com.afterframe.backend.catalog;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("tmdb-poster-import")
class TmdbPosterImport implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(TmdbPosterImport.class);
    private static final Pattern IMDB_ID = Pattern.compile("^tt[0-9]+$");
    private static final Pattern POSTER_PATH = Pattern.compile("^/[A-Za-z0-9._-]+$");
    private static final String DEFAULT_BASE_URL = "https://api.themoviedb.org";
    private static final int BATCH_SIZE = 200;
    private static final int DEFAULT_CONCURRENCY = 8;
    private static final int MAX_RETRIES = 3;

    private final JdbcTemplate jdbc;
    private final Environment environment;
    private final JsonMapper json = JsonMapper.builder().build();

    TmdbPosterImport(JdbcTemplate jdbc, Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments arguments) throws Exception {
        if (!environment.matchesProfiles("local-db")) {
            throw new IllegalArgumentException("Enable local-db with the tmdb-poster-import profile.");
        }
        Auth auth = resolveAuth();
        boolean onlyMissing = arguments.containsOption("only-missing");
        int limit = parseIntOption(arguments, "limit", Integer.MAX_VALUE, 1, Integer.MAX_VALUE);
        int concurrency = parseIntOption(arguments, "concurrency", DEFAULT_CONCURRENCY, 1, 16);
        String baseUrl = parseBaseUrl(arguments);
        Summary summary = importPosters(auth, baseUrl, onlyMissing, limit, concurrency);
        LOG.info("TMDB poster import complete: {} films matched, {} skipped/no-poster, {} failed, {} total checked.",
                summary.matched(), summary.noPoster(), summary.failed(), summary.checked());
    }

    Summary importPosters(Auth auth, String baseUrl, boolean onlyMissing, int limit, int concurrency) throws Exception {
        String sql = onlyMissing
                ? """
                  SELECT e.movie_id, min(e.external_id) AS imdb_id
                  FROM movie_external_ids e
                  LEFT JOIN movie_posters p ON p.movie_id = e.movie_id
                  WHERE e.provider = 'imdb' AND p.movie_id IS NULL
                  GROUP BY e.movie_id
                  ORDER BY e.movie_id
                  """
                : """
                  SELECT e.movie_id, min(e.external_id) AS imdb_id
                  FROM movie_external_ids e
                  WHERE e.provider = 'imdb'
                  GROUP BY e.movie_id
                  ORDER BY e.movie_id
                  """;
        List<MovieTarget> allTargets = jdbc.query(sql, (row, index) ->
                new MovieTarget(row.getLong("movie_id"), row.getString("imdb_id")));
        List<MovieTarget> targets = allTargets.stream()
                .filter(t -> t.imdbId() != null && IMDB_ID.matcher(t.imdbId()).matches())
                .limit(limit)
                .toList();
        if (targets.isEmpty()) {
            return new Summary(0, 0, 0, 0);
        }

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        AtomicInteger processed = new AtomicInteger();
        AtomicInteger matchedCount = new AtomicInteger();
        AtomicInteger noPosterCount = new AtomicInteger();
        AtomicInteger failedCount = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        try {
            List<PosterRow> buffer = new ArrayList<>(BATCH_SIZE);
            for (int start = 0; start < targets.size(); start += BATCH_SIZE) {
                List<MovieTarget> chunk = targets.subList(start, Math.min(start + BATCH_SIZE, targets.size()));
                List<Future<LookupResult>> futures = new ArrayList<>(chunk.size());
                for (MovieTarget target : chunk) {
                    futures.add(pool.submit(() -> lookupPoster(client, baseUrl, auth, target)));
                }
                for (Future<LookupResult> future : futures) {
                    LookupResult result = future.get();
                    int done = processed.incrementAndGet();
                    if (result.poster() != null) {
                        buffer.add(result.poster());
                        matchedCount.incrementAndGet();
                    } else if (result.failed()) {
                        failedCount.incrementAndGet();
                    } else {
                        noPosterCount.incrementAndGet();
                    }
                    if (done % 250 == 0 || done == targets.size()) {
                        LOG.info("TMDB poster progress: {}/{} checked ({} matched, {} no-poster, {} failed)",
                                done, targets.size(), matchedCount.get(), noPosterCount.get(), failedCount.get());
                    }
                }
                if (!buffer.isEmpty()) {
                    flushBatch(buffer);
                    buffer.clear();
                }
            }
        } catch (ExecutionException e) {
            throw new IllegalStateException("TMDB poster lookup failed.", e.getCause());
        } finally {
            pool.shutdownNow();
        }
        return new Summary(matchedCount.get(), noPosterCount.get(), failedCount.get(), targets.size());
    }

    private LookupResult lookupPoster(HttpClient client, String baseUrl, Auth auth, MovieTarget target) {
        String encodedId = URLEncoder.encode(target.imdbId(), StandardCharsets.UTF_8);
        String url = baseUrl + "/3/find/" + encodedId + "?external_source=imdb_id";
        if (!auth.bearer()) {
            url += "&api_key=" + URLEncoder.encode(auth.secret(), StandardCharsets.UTF_8);
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
                .header("User-Agent", "AfterFrame/1.0 (poster-importer)")
                .GET();
        if (auth.bearer()) {
            builder.header("Authorization", "Bearer " + auth.secret());
        }
        HttpRequest request = builder.build();

        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status == 200) {
                    return parseFindResponse(target.movieId(), response.body());
                }
                if (status == 401 || status == 403) {
                    throw new IllegalStateException("TMDB rejected the provided credentials (HTTP " + status + ").");
                }
                if (status == 429 || status >= 500) {
                    if (attempt < MAX_RETRIES) {
                        long waitMs = retryDelayMs(response, attempt);
                        Thread.sleep(waitMs);
                        continue;
                    }
                    return LookupResult.failure();
                }
                return LookupResult.empty();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return LookupResult.failure();
            } catch (IOException networkError) {
                if (attempt < MAX_RETRIES) {
                    try {
                        Thread.sleep(500L * (1L << attempt));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return LookupResult.failure();
                    }
                    continue;
                }
                return LookupResult.failure();
            }
        }
        return LookupResult.failure();
    }

    private LookupResult parseFindResponse(long movieId, String body) {
        try {
            JsonNode root = json.readTree(body);
            JsonNode results = root.path("movie_results");
            if (!results.isArray() || results.isEmpty()) {
                return LookupResult.empty();
            }
            for (JsonNode movie : results) {
                long tmdbId = movie.path("id").longValue(0);
                String posterPath = movie.path("poster_path").stringValue("");
                if (tmdbId > 0 && POSTER_PATH.matcher(posterPath).matches()) {
                    return LookupResult.found(new PosterRow(movieId, tmdbId, posterPath));
                }
            }
            return LookupResult.empty();
        } catch (RuntimeException invalidJson) {
            return LookupResult.failure();
        }
    }

    private void flushBatch(List<PosterRow> rows) {
        jdbc.batchUpdate("""
                INSERT INTO movie_posters (movie_id, provider, tmdb_id, poster_path, retrieved_at)
                VALUES (?, 'tmdb', ?, ?, statement_timestamp())
                ON CONFLICT (movie_id) DO UPDATE SET
                    tmdb_id = EXCLUDED.tmdb_id,
                    poster_path = EXCLUDED.poster_path,
                    retrieved_at = statement_timestamp()
                """, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                PosterRow row = rows.get(i);
                ps.setLong(1, row.movieId());
                ps.setLong(2, row.tmdbId());
                ps.setString(3, row.posterPath());
            }

            @Override
            public int getBatchSize() {
                return rows.size();
            }
        });
    }

    private static long retryDelayMs(HttpResponse<?> response, int attempt) {
        return response.headers().firstValue("Retry-After")
                .map(value -> {
                    try {
                        return Math.min(10_000L, Math.max(500L, Long.parseLong(value.strip()) * 1000L));
                    } catch (NumberFormatException ignored) {
                        return 1000L * (1L << attempt);
                    }
                })
                .orElse(1000L * (1L << attempt));
    }

    private Auth resolveAuth() {
        String bearer = firstNonBlank(
                environment.getProperty("TMDB_READ_ACCESS_TOKEN"),
                environment.getProperty("TMDB_ACCESS_TOKEN"));
        if (bearer != null) {
            return new Auth(bearer, true);
        }
        String apiKey = environment.getProperty("TMDB_API_KEY");
        if (apiKey != null && !apiKey.isBlank()) {
            String trimmed = apiKey.strip();
            // Auto-detect TMDB v4 JWT Read Access Token passed in TMDB_API_KEY.
            boolean looksLikeJwt = trimmed.startsWith("eyJ") && trimmed.chars().filter(c -> c == '.').count() == 2;
            return new Auth(trimmed, looksLikeJwt);
        }
        throw new IllegalArgumentException(
                "Set TMDB_READ_ACCESS_TOKEN (v4 Bearer token) or TMDB_API_KEY (v3 API key) in the environment.");
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }
        return null;
    }

    private static String parseBaseUrl(ApplicationArguments arguments) {
        List<String> values = arguments.getOptionValues("tmdb-base-url");
        if (values == null || values.isEmpty()) {
            return DEFAULT_BASE_URL;
        }
        String url = values.getFirst().strip();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static int parseIntOption(ApplicationArguments arguments, String name, int defaultValue, int min, int max) {
        List<String> values = arguments.getOptionValues(name);
        if (values == null || values.isEmpty()) {
            return defaultValue;
        }
        int parsed = Integer.parseInt(values.getFirst().strip());
        if (parsed < min || parsed > max) {
            throw new IllegalArgumentException("--" + name + " must be between " + min + " and " + max + ".");
        }
        return parsed;
    }

    record Auth(String secret, boolean bearer) {}
    private record MovieTarget(long movieId, String imdbId) {}
    private record PosterRow(long movieId, long tmdbId, String posterPath) {}
    private record LookupResult(PosterRow poster, boolean failed) {
        static LookupResult found(PosterRow poster) { return new LookupResult(poster, false); }
        static LookupResult empty() { return new LookupResult(null, false); }
        static LookupResult failure() { return new LookupResult(null, true); }
    }
    record Summary(int matched, int noPoster, int failed, int checked) {}
}
