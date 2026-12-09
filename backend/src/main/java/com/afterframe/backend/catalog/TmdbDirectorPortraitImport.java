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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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
@Profile("tmdb-director-portrait-import")
class TmdbDirectorPortraitImport implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(TmdbDirectorPortraitImport.class);
    private static final Pattern QID = Pattern.compile("^Q[1-9][0-9]*$");
    private static final Pattern IMDB_PERSON_ID = Pattern.compile("^nm[0-9]+$");
    private static final Pattern TMDB_ID = Pattern.compile("^[1-9][0-9]*$");
    private static final Pattern PROFILE_PATH = Pattern.compile("^/[A-Za-z0-9._-]+$");
    private static final String DEFAULT_BASE_URL = "https://api.themoviedb.org";
    private static final String DEFAULT_SPARQL_URL = "https://query.wikidata.org/sparql";
    private static final String USER_AGENT = "AfterFrameCatalogImporter/1.0 (https://afterframefilm.com)";
    private static final int SPARQL_CHUNK_SIZE = 250;
    private static final int BATCH_SIZE = 200;
    private static final int DEFAULT_CONCURRENCY = 8;
    private static final int MAX_RETRIES = 3;

    private final JdbcTemplate jdbc;
    private final Environment environment;
    private final JsonMapper json = JsonMapper.builder().build();

    TmdbDirectorPortraitImport(JdbcTemplate jdbc, Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments arguments) throws Exception {
        if (!environment.matchesProfiles("local-db")) {
            throw new IllegalArgumentException("Enable local-db with the tmdb-director-portrait-import profile.");
        }
        Auth auth = resolveAuth();
        boolean onlyMissing = arguments.containsOption("only-missing");
        boolean skipWikidata = arguments.containsOption("skip-wikidata");
        int limit = parseIntOption(arguments, "limit", Integer.MAX_VALUE, 1, Integer.MAX_VALUE);
        int concurrency = parseIntOption(arguments, "concurrency", DEFAULT_CONCURRENCY, 1, 16);
        String baseUrl = parseBaseUrl(arguments);
        Summary summary = importPortraits(auth, baseUrl, DEFAULT_SPARQL_URL, onlyMissing, skipWikidata, limit, concurrency);
        LOG.info("TMDB director portrait import complete: {} matched, {} skipped/no-portrait, {} failed, {} total checked.",
                summary.matched(), summary.noPortrait(), summary.failed(), summary.checked());
    }

    Summary importPortraits(Auth auth, String baseUrl, String sparqlUrl, boolean onlyMissing, boolean skipWikidata,
                            int limit, int concurrency) throws Exception {
        String sql = onlyMissing
                ? """
                  SELECT d.id, d.wikidata_qid, d.display_name
                  FROM directors d
                  LEFT JOIN director_portraits p ON p.director_id = d.id
                  WHERE p.director_id IS NULL
                  ORDER BY d.id
                  """
                : """
                  SELECT d.id, d.wikidata_qid, d.display_name
                  FROM directors d
                  ORDER BY d.id
                  """;
        List<DirectorTarget> targets = jdbc.query(sql, (row, index) ->
                        new DirectorTarget(row.getLong("id"), row.getString("wikidata_qid"), row.getString("display_name")))
                .stream()
                .limit(limit)
                .toList();
        if (targets.isEmpty()) {
            return new Summary(0, 0, 0, 0);
        }

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        Map<String, ExternalPersonIds> externalIds = skipWikidata
                ? Map.of()
                : resolveWikidataIds(client, sparqlUrl, targets);

        AtomicInteger processed = new AtomicInteger();
        AtomicInteger matchedCount = new AtomicInteger();
        AtomicInteger noPortraitCount = new AtomicInteger();
        AtomicInteger failedCount = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        try {
            List<PortraitRow> buffer = new ArrayList<>(BATCH_SIZE);
            for (int start = 0; start < targets.size(); start += BATCH_SIZE) {
                List<DirectorTarget> chunk = targets.subList(start, Math.min(start + BATCH_SIZE, targets.size()));
                List<Future<LookupResult>> futures = new ArrayList<>(chunk.size());
                for (DirectorTarget target : chunk) {
                    ExternalPersonIds ids = target.wikidataQid() == null ? null : externalIds.get(target.wikidataQid());
                    futures.add(pool.submit(() -> lookupPortrait(client, baseUrl, auth, target, ids)));
                }
                for (Future<LookupResult> future : futures) {
                    LookupResult result = future.get();
                    int done = processed.incrementAndGet();
                    if (result.portrait() != null) {
                        buffer.add(result.portrait());
                        matchedCount.incrementAndGet();
                    } else if (result.failed()) {
                        failedCount.incrementAndGet();
                    } else {
                        noPortraitCount.incrementAndGet();
                    }
                    if (done % 500 == 0 || done == targets.size()) {
                        LOG.info("TMDB director portrait progress: {}/{} checked ({} matched, {} no-portrait, {} failed).",
                                done, targets.size(), matchedCount.get(), noPortraitCount.get(), failedCount.get());
                    }
                }
                if (!buffer.isEmpty()) {
                    saveBatch(buffer);
                    buffer.clear();
                }
            }
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) throw ex;
            throw new RuntimeException(cause);
        } finally {
            pool.shutdownNow();
        }
        return new Summary(targets.size(), matchedCount.get(), noPortraitCount.get(), failedCount.get());
    }

    private Map<String, ExternalPersonIds> resolveWikidataIds(HttpClient client, String sparqlUrl,
                                                              List<DirectorTarget> targets) {
        List<String> qids = targets.stream()
                .map(DirectorTarget::wikidataQid)
                .filter(q -> q != null && QID.matcher(q).matches())
                .distinct()
                .toList();
        if (qids.isEmpty()) {
            return Map.of();
        }
        Map<String, ExternalPersonIds> mapped = new HashMap<>();
        int totalChunks = Math.ceilDiv(qids.size(), SPARQL_CHUNK_SIZE);
        for (int start = 0; start < qids.size(); start += SPARQL_CHUNK_SIZE) {
            int chunkIndex = (start / SPARQL_CHUNK_SIZE) + 1;
            List<String> chunk = qids.subList(start, Math.min(start + SPARQL_CHUNK_SIZE, qids.size()));
            try {
                querySparqlChunk(client, sparqlUrl, chunk, mapped);
            } catch (Exception e) {
                LOG.warn("Wikidata SPARQL chunk {}/{} failed ({}); falling back to TMDB name search for this chunk.",
                        chunkIndex, totalChunks, e.getMessage());
            }
            if (chunkIndex % 10 == 0 || chunkIndex == totalChunks) {
                LOG.info("Wikidata director ID mapping: chunk {}/{} ({} directors mapped to TMDB/IMDb IDs).",
                        chunkIndex, totalChunks, mapped.size());
            }
        }
        return mapped;
    }

    private void querySparqlChunk(HttpClient client, String sparqlUrl, List<String> qids,
                                  Map<String, ExternalPersonIds> out) throws IOException, InterruptedException {
        String values = qids.stream().map(q -> "wd:" + q).collect(Collectors.joining(" "));
        String query = "SELECT ?item ?tmdb ?imdb WHERE { VALUES ?item { " + values + " } "
                + "OPTIONAL { ?item wdt:P4985 ?tmdb. } "
                + "OPTIONAL { ?item wdt:P345 ?imdb. } }";
        String body = "query=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(sparqlUrl))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/sparql-results+json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("User-Agent", USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status == 200) {
                JsonNode bindings = json.readTree(response.body()).path("results").path("bindings");
                if (bindings.isArray()) {
                    for (JsonNode row : bindings) {
                        String itemUri = row.path("item").path("value").stringValue("");
                        int slash = itemUri.lastIndexOf('/');
                        String qid = slash >= 0 ? itemUri.substring(slash + 1) : "";
                        if (!QID.matcher(qid).matches()) continue;
                        String tmdbRaw = row.path("tmdb").path("value").stringValue("").strip();
                        String imdbRaw = row.path("imdb").path("value").stringValue("").strip();
                        Long tmdbId = TMDB_ID.matcher(tmdbRaw).matches() ? Long.parseLong(tmdbRaw) : null;
                        String imdbId = IMDB_PERSON_ID.matcher(imdbRaw).matches() ? imdbRaw : null;
                        if (tmdbId == null && imdbId == null) continue;
                        out.merge(qid, new ExternalPersonIds(tmdbId, imdbId), (existing, incoming) ->
                                new ExternalPersonIds(
                                        existing.tmdbPersonId() != null ? existing.tmdbPersonId() : incoming.tmdbPersonId(),
                                        existing.imdbPersonId() != null ? existing.imdbPersonId() : incoming.imdbPersonId()));
                    }
                }
                return;
            }
            if ((status == 429 || status >= 500) && attempt < MAX_RETRIES) {
                Thread.sleep(1500L * attempt);
                continue;
            }
            throw new IOException("SPARQL HTTP " + status);
        }
    }

    private LookupResult lookupPortrait(HttpClient client, String baseUrl, Auth auth,
                                        DirectorTarget target, ExternalPersonIds ids) {
        try {
            if (ids != null && ids.tmdbPersonId() != null) {
                LookupResult direct = lookupByTmdbId(client, baseUrl, auth, target.directorId(), ids.tmdbPersonId());
                if (direct.portrait() != null || direct.failed()) {
                    return direct;
                }
            }
            if (ids != null && ids.imdbPersonId() != null) {
                LookupResult byImdb = lookupByImdbId(client, baseUrl, auth, target.directorId(), ids.imdbPersonId());
                if (byImdb.portrait() != null || byImdb.failed()) {
                    return byImdb;
                }
            }
            if (target.displayName() != null && !target.displayName().isBlank()) {
                return lookupByName(client, baseUrl, auth, target);
            }
            return new LookupResult(null, false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new LookupResult(null, true);
        } catch (Exception e) {
            LOG.debug("TMDB portrait lookup error for director {}: {}", target.directorId(), e.getMessage());
            return new LookupResult(null, true);
        }
    }

    private LookupResult lookupByTmdbId(HttpClient client, String baseUrl, Auth auth, long directorId, long tmdbPersonId)
            throws IOException, InterruptedException {
        String url = baseUrl + "/3/person/" + tmdbPersonId;
        HttpResponse<String> response = sendWithRetry(client, url, auth);
        if (response == null) return new LookupResult(null, true);
        if (response.statusCode() == 404) return new LookupResult(null, false);
        if (response.statusCode() != 200) return new LookupResult(null, true);
        JsonNode root = json.readTree(response.body());
        String path = root.path("profile_path").isString() ? root.path("profile_path").stringValue().strip() : "";
        if (!PROFILE_PATH.matcher(path).matches()) {
            return new LookupResult(null, false);
        }
        return new LookupResult(new PortraitRow(directorId, tmdbPersonId, path), false);
    }

    private LookupResult lookupByImdbId(HttpClient client, String baseUrl, Auth auth, long directorId, String imdbId)
            throws IOException, InterruptedException {
        String encoded = URLEncoder.encode(imdbId, StandardCharsets.UTF_8);
        String url = baseUrl + "/3/find/" + encoded + "?external_source=imdb_id";
        HttpResponse<String> response = sendWithRetry(client, url, auth);
        if (response == null) return new LookupResult(null, true);
        if (response.statusCode() == 404) return new LookupResult(null, false);
        if (response.statusCode() != 200) return new LookupResult(null, true);
        JsonNode results = json.readTree(response.body()).path("person_results");
        if (!results.isArray() || results.isEmpty()) return new LookupResult(null, false);
        JsonNode first = results.get(0);
        long tmdbId = first.path("id").longValue(0);
        String path = first.path("profile_path").isString() ? first.path("profile_path").stringValue().strip() : "";
        if (tmdbId <= 0 || !PROFILE_PATH.matcher(path).matches()) {
            return new LookupResult(null, false);
        }
        return new LookupResult(new PortraitRow(directorId, tmdbId, path), false);
    }

    private LookupResult lookupByName(HttpClient client, String baseUrl, Auth auth, DirectorTarget target)
            throws IOException, InterruptedException {
        String encoded = URLEncoder.encode(target.displayName().strip(), StandardCharsets.UTF_8);
        String url = baseUrl + "/3/search/person?query=" + encoded + "&include_adult=false";
        HttpResponse<String> response = sendWithRetry(client, url, auth);
        if (response == null) return new LookupResult(null, true);
        if (response.statusCode() == 404) return new LookupResult(null, false);
        if (response.statusCode() != 200) return new LookupResult(null, true);
        JsonNode results = json.readTree(response.body()).path("results");
        if (!results.isArray() || results.isEmpty()) return new LookupResult(null, false);
        String wantedName = target.displayName().strip().toLowerCase(Locale.ROOT);
        for (JsonNode item : results) {
            String department = item.path("known_for_department").stringValue("");
            String name = item.path("name").stringValue("").strip().toLowerCase(Locale.ROOT);
            long tmdbId = item.path("id").longValue(0);
            String path = item.path("profile_path").isString() ? item.path("profile_path").stringValue().strip() : "";
            if ("Directing".equalsIgnoreCase(department)
                    && name.equals(wantedName)
                    && tmdbId > 0
                    && PROFILE_PATH.matcher(path).matches()) {
                return new LookupResult(new PortraitRow(target.directorId(), tmdbId, path), false);
            }
        }
        return new LookupResult(null, false);
    }

    private HttpResponse<String> sendWithRetry(HttpClient client, String baseRequestUrl, Auth auth)
            throws IOException, InterruptedException {
        String url = baseRequestUrl;
        if (!auth.isBearer()) {
            url += (url.contains("?") ? "&" : "?") + "api_key=" + URLEncoder.encode(auth.secret(), StandardCharsets.UTF_8);
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
                .GET();
        if (auth.isBearer()) {
            builder.header("Authorization", "Bearer " + auth.secret());
        }
        HttpRequest request = builder.build();
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status == 429) {
                long waitMs = response.headers().firstValue("Retry-After")
                        .map(v -> {
                            try {
                                return Math.min(10_000L, Math.max(1000L, Long.parseLong(v.strip()) * 1000L));
                            } catch (NumberFormatException ignored) {
                                return 2000L;
                            }
                        }).orElse(2000L);
                Thread.sleep(waitMs);
                continue;
            }
            if (status >= 500 && attempt < MAX_RETRIES) {
                Thread.sleep(1000L * attempt);
                continue;
            }
            return response;
        }
        return null;
    }

    private void saveBatch(List<PortraitRow> rows) {
        jdbc.batchUpdate("""
                INSERT INTO director_portraits (director_id, provider, tmdb_person_id, profile_path, retrieved_at)
                VALUES (?, 'tmdb', ?, ?, statement_timestamp())
                ON CONFLICT (director_id) DO UPDATE SET
                    tmdb_person_id = EXCLUDED.tmdb_person_id,
                    profile_path = EXCLUDED.profile_path,
                    retrieved_at = statement_timestamp()
                """, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                PortraitRow row = rows.get(i);
                ps.setLong(1, row.directorId());
                ps.setLong(2, row.tmdbPersonId());
                ps.setString(3, row.profilePath());
            }

            @Override
            public int getBatchSize() {
                return rows.size();
            }
        });
    }

    private Auth resolveAuth() {
        String bearer = firstNonBlank(environment.getProperty("TMDB_READ_ACCESS_TOKEN"),
                System.getenv("TMDB_READ_ACCESS_TOKEN"));
        if (bearer != null) {
            return new Auth(bearer, true);
        }
        String apiKey = firstNonBlank(environment.getProperty("TMDB_API_KEY"),
                System.getenv("TMDB_API_KEY"));
        if (apiKey != null) {
            return new Auth(apiKey, false);
        }
        throw new IllegalStateException("Set TMDB_API_KEY or TMDB_READ_ACCESS_TOKEN to import director portraits.");
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.strip();
        if (b != null && !b.isBlank()) return b.strip();
        return null;
    }

    private static int parseIntOption(ApplicationArguments arguments, String name, int defaultValue, int min, int max) {
        List<String> values = arguments.getOptionValues(name);
        if (values == null || values.isEmpty() || values.getFirst().isBlank()) {
            return defaultValue;
        }
        int parsed = Integer.parseInt(values.getFirst().strip());
        if (parsed < min || parsed > max) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max + ".");
        }
        return parsed;
    }

    private static String parseBaseUrl(ApplicationArguments arguments) {
        List<String> values = arguments.getOptionValues("base-url");
        if (values == null || values.isEmpty() || values.getFirst().isBlank()) {
            return DEFAULT_BASE_URL;
        }
        String raw = values.getFirst().strip();
        return raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
    }

    record Auth(String secret, boolean isBearer) {}
    private record DirectorTarget(long directorId, String wikidataQid, String displayName) {}
    private record ExternalPersonIds(Long tmdbPersonId, String imdbPersonId) {}
    private record PortraitRow(long directorId, long tmdbPersonId, String profilePath) {}
    private record LookupResult(PortraitRow portrait, boolean failed) {}
    record Summary(int checked, int matched, int noPortrait, int failed) {}
}
