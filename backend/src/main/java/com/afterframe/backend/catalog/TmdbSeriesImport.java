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
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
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
    private static final Pattern WIKIDATA_QID = Pattern.compile("^Q[1-9][0-9]*$");
    private static final Pattern POSTER_PATH = Pattern.compile("^/[A-Za-z0-9._-]+$");
    private static final int DEFAULT_TV_TARGET = 28_000;
    private static final int DEFAULT_ANIME_TARGET = 14_000;
    private static final int DEFAULT_DOC_TARGET = 8_000;
    private static final int DEFAULT_CONCURRENCY = 10;
    private static final int CHUNK_SIZE = 200;
    private static final int MAX_RETRIES = 4;

    // TMDB TV genre IDs -> Wikidata QID + canonical label
    private static final Map<Integer, FeatureRef> TV_GENRES = Map.ofEntries(
            Map.entry(10759, new FeatureRef("Q188473", "action & adventure")),
            Map.entry(16, new FeatureRef("Q202866", "animation")),
            Map.entry(35, new FeatureRef("Q157443", "comedy")),
            Map.entry(80, new FeatureRef("Q959790", "crime")),
            Map.entry(99, new FeatureRef("Q93204", "documentary")),
            Map.entry(18, new FeatureRef("Q130232", "drama")),
            Map.entry(10751, new FeatureRef("Q1361932", "family")),
            Map.entry(10762, new FeatureRef("Q2143665", "kids")),
            Map.entry(9648, new FeatureRef("Q1200678", "mystery")),
            Map.entry(10763, new FeatureRef("Q27968055", "news")),
            Map.entry(10764, new FeatureRef("Q182415", "reality")),
            Map.entry(10765, new FeatureRef("Q471839", "sci-fi & fantasy")),
            Map.entry(10766, new FeatureRef("Q23739", "soap")),
            Map.entry(10767, new FeatureRef("Q622812", "talk")),
            Map.entry(10768, new FeatureRef("Q369747", "war & politics")),
            Map.entry(37, new FeatureRef("Q172980", "western"))
    );

    // Common ISO-3166-1 country codes -> Wikidata QID + label
    private static final Map<String, FeatureRef> COUNTRIES = Map.ofEntries(
            Map.entry("US", new FeatureRef("Q30", "United States")),
            Map.entry("JP", new FeatureRef("Q17", "Japan")),
            Map.entry("GB", new FeatureRef("Q145", "United Kingdom")),
            Map.entry("KR", new FeatureRef("Q884", "South Korea")),
            Map.entry("CN", new FeatureRef("Q148", "China")),
            Map.entry("TW", new FeatureRef("Q865", "Taiwan")),
            Map.entry("HK", new FeatureRef("Q8646", "Hong Kong")),
            Map.entry("CA", new FeatureRef("Q16", "Canada")),
            Map.entry("FR", new FeatureRef("Q142", "France")),
            Map.entry("DE", new FeatureRef("Q183", "Germany")),
            Map.entry("ES", new FeatureRef("Q29", "Spain")),
            Map.entry("MX", new FeatureRef("Q96", "Mexico")),
            Map.entry("IT", new FeatureRef("Q38", "Italy")),
            Map.entry("AU", new FeatureRef("Q408", "Australia")),
            Map.entry("IN", new FeatureRef("Q668", "India")),
            Map.entry("BR", new FeatureRef("Q155", "Brazil")),
            Map.entry("AR", new FeatureRef("Q414", "Argentina")),
            Map.entry("CO", new FeatureRef("Q739", "Colombia")),
            Map.entry("SE", new FeatureRef("Q34", "Sweden")),
            Map.entry("DK", new FeatureRef("Q35", "Denmark")),
            Map.entry("NO", new FeatureRef("Q20", "Norway")),
            Map.entry("NL", new FeatureRef("Q55", "Netherlands")),
            Map.entry("BE", new FeatureRef("Q31", "Belgium")),
            Map.entry("PL", new FeatureRef("Q36", "Poland")),
            Map.entry("RU", new FeatureRef("Q159", "Russia")),
            Map.entry("TR", new FeatureRef("Q43", "Turkey")),
            Map.entry("TH", new FeatureRef("Q869", "Thailand")),
            Map.entry("IE", new FeatureRef("Q27", "Ireland")),
            Map.entry("NZ", new FeatureRef("Q664", "New Zealand")),
            Map.entry("IL", new FeatureRef("Q801", "Israel"))
    );

    // Common ISO-639-1 language codes -> Wikidata QID + label
    private static final Map<String, FeatureRef> LANGUAGES = Map.ofEntries(
            Map.entry("en", new FeatureRef("Q1860", "English")),
            Map.entry("ja", new FeatureRef("Q5287", "Japanese")),
            Map.entry("zh", new FeatureRef("Q7850", "Chinese")),
            Map.entry("ko", new FeatureRef("Q9176", "Korean")),
            Map.entry("es", new FeatureRef("Q1321", "Spanish")),
            Map.entry("fr", new FeatureRef("Q150", "French")),
            Map.entry("de", new FeatureRef("Q188", "German")),
            Map.entry("it", new FeatureRef("Q652", "Italian")),
            Map.entry("pt", new FeatureRef("Q5146", "Portuguese")),
            Map.entry("ru", new FeatureRef("Q7737", "Russian")),
            Map.entry("hi", new FeatureRef("Q1568", "Hindi")),
            Map.entry("ar", new FeatureRef("Q13955", "Arabic")),
            Map.entry("tr", new FeatureRef("Q256", "Turkish")),
            Map.entry("th", new FeatureRef("Q9217", "Thai")),
            Map.entry("sv", new FeatureRef("Q9027", "Swedish")),
            Map.entry("da", new FeatureRef("Q9035", "Danish")),
            Map.entry("no", new FeatureRef("Q9043", "Norwegian")),
            Map.entry("nl", new FeatureRef("Q7411", "Dutch")),
            Map.entry("pl", new FeatureRef("Q809", "Polish")),
            Map.entry("he", new FeatureRef("Q9288", "Hebrew")),
            Map.entry("cn", new FeatureRef("Q9186", "Cantonese"))
    );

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
        Set<String> seenQids = ConcurrentHashMap.newKeySet();
        seenQids.addAll(jdbc.queryForList(
                "SELECT wikidata_qid FROM movies WHERE wikidata_qid IS NOT NULL", String.class));
        LOG.info("Loaded {} already-imported TMDB TV IDs and {} existing Wikidata QIDs (resumable).",
                seenTmdbIds.size(), seenQids.size());

        importCategory(client, auth, baseUrl, "ANIME", animeTarget, "&with_genres=16", seenTmdbIds, seenQids, concurrency);
        importCategory(client, auth, baseUrl, "DOCUMENTARY", docTarget, "&with_genres=99&without_genres=16", seenTmdbIds, seenQids, concurrency);
        importCategory(client, auth, baseUrl, "TV_SERIES", tvTarget, "&without_genres=16,99", seenTmdbIds, seenQids, concurrency);

        LOG.info("TMDB 50k series/anime/documentary import finished cleanly.");
    }

    private void importCategory(HttpClient client, Auth auth, String baseUrl, String mediaType,
                                int targetTotal, String genreFilter, Set<Integer> seenTmdbIds,
                                Set<String> seenQids, int concurrency) throws Exception {
        Integer existingCount = jdbc.queryForObject(
                "SELECT count(*) FROM movies WHERE media_type = ?", Integer.class, mediaType);
        int alreadyHave = existingCount == null ? 0 : existingCount;
        int remaining = Math.max(0, targetTotal - alreadyHave);
        LOG.info("[{}] Existing: {}, target: {}, remaining to import: {}", mediaType, alreadyHave, targetTotal, remaining);
        if (remaining == 0) return;

        List<Integer> discoveredIds = discoverTmdbIds(client, auth, baseUrl, mediaType, genreFilter, remaining, seenTmdbIds);
        LOG.info("[{}] Discovered {} new TMDB TV IDs to enrich & batch-save.", mediaType, discoveredIds.size());
        if (discoveredIds.isEmpty()) return;

        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        AtomicInteger saved = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        try {
            for (int start = 0; start < discoveredIds.size(); start += CHUNK_SIZE) {
                int end = Math.min(discoveredIds.size(), start + CHUNK_SIZE);
                List<Integer> chunk = discoveredIds.subList(start, end);
                List<Future<ShowPayload>> futures = new ArrayList<>(chunk.size());
                for (Integer tmdbId : chunk) {
                    futures.add(pool.submit(() -> fetchShowDetail(client, auth, baseUrl, tmdbId, mediaType)));
                }
                List<ShowPayload> ready = new ArrayList<>(chunk.size());
                for (Future<ShowPayload> f : futures) {
                    try {
                        ShowPayload payload = f.get();
                        if (payload != null) {
                            ready.add(payload);
                        } else {
                            failed.incrementAndGet();
                        }
                    } catch (ExecutionException e) {
                        if (failed.incrementAndGet() <= 5) {
                            LOG.warn("[{}] Failed to fetch show: {}", mediaType,
                                    e.getCause() == null ? e.getMessage() : e.getCause().getMessage());
                        }
                    }
                }
                if (!ready.isEmpty()) {
                    int written = persistChunk(ready, seenQids);
                    saved.addAndGet(written);
                }
                LOG.info("[{}] Progress: {}/{} saved ({} failed).",
                        mediaType, saved.get(), discoveredIds.size(), failed.get());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private List<Integer> discoverTmdbIds(HttpClient client, Auth auth, String baseUrl, String mediaType,
                                          String genreFilter, int needed, Set<Integer> seenTmdbIds) {
        List<Integer> collected = new ArrayList<>(needed);

        // Pass 1: Global top-voted of all time (up to 10,000 items) so classics & major hits come first!
        discoverWindow(client, auth, baseUrl, genreFilter, "", needed, seenTmdbIds, collected);
        LOG.info("[{}] Global top-voted discovery: {}/{} IDs queued.", mediaType, collected.size(), needed);

        // Pass 2: Year-by-year slices for anything beyond TMDB's 500-page / 10,000-item cap.
        if (collected.size() < needed) {
            List<int[]> windows = new ArrayList<>();
            for (int year = 2026; year >= 1985; year--) {
                windows.add(new int[] { year, year });
            }
            windows.add(new int[] { 1970, 1984 });
            windows.add(new int[] { 1950, 1969 });
            windows.add(new int[] { 1900, 1949 });

            for (int[] win : windows) {
                if (collected.size() >= needed) break;
                String dateFilter = "&first_air_date.gte=" + win[0] + "-01-01&first_air_date.lte=" + win[1] + "-12-31";
                discoverWindow(client, auth, baseUrl, genreFilter, dateFilter, needed, seenTmdbIds, collected);
                if (collected.size() % 1000 < 40 || collected.size() >= needed) {
                    LOG.info("[{}] Year-slice discovery through {}-{}: {}/{} IDs queued.",
                            mediaType, win[0], win[1], collected.size(), needed);
                }
            }
        }
        return collected;
    }

    private void discoverWindow(HttpClient client, Auth auth, String baseUrl, String genreFilter,
                                String dateFilter, int needed, Set<Integer> seenTmdbIds, List<Integer> collected) {
        int totalPages = 1;
        for (int page = 1; page <= Math.min(totalPages, 500) && collected.size() < needed; page++) {
            String url = baseUrl + "/3/discover/tv?sort_by=vote_count.desc&include_adult=false"
                    + dateFilter + genreFilter + "&page=" + page;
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

        String wikidataQid = root.path("external_ids").path("wikidata_id").asString("").strip();
        if (!WIKIDATA_QID.matcher(wikidataQid).matches()) wikidataQid = null;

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

        List<FeatureRow> features = new ArrayList<>();
        Set<String> featureKeys = new HashSet<>();
        JsonNode genresNode = root.path("genres");
        if (genresNode.isArray()) {
            for (JsonNode g : genresNode) {
                FeatureRef ref = TV_GENRES.get(g.path("id").asInt(-1));
                if (ref != null && featureKeys.add("GENRE:" + ref.qid())) {
                    features.add(new FeatureRow("GENRE", ref.qid(), ref.label()));
                }
            }
        }
        JsonNode countriesNode = root.path("origin_country");
        if (countriesNode.isArray()) {
            for (JsonNode c : countriesNode) {
                FeatureRef ref = COUNTRIES.get(c.asString("").toUpperCase(Locale.ROOT));
                if (ref != null && featureKeys.add("COUNTRY:" + ref.qid())) {
                    features.add(new FeatureRow("COUNTRY", ref.qid(), ref.label()));
                }
            }
        }
        String origLang = root.path("original_language").asString("").toLowerCase(Locale.ROOT);
        FeatureRef origLangRef = LANGUAGES.get(origLang);
        if (origLangRef != null && featureKeys.add("LANGUAGE:" + origLangRef.qid())) {
            features.add(new FeatureRow("LANGUAGE", origLangRef.qid(), origLangRef.label()));
        }
        JsonNode langsNode = root.path("spoken_languages");
        if (langsNode.isArray()) {
            for (JsonNode l : langsNode) {
                FeatureRef ref = LANGUAGES.get(l.path("iso_639_1").asString("").toLowerCase(Locale.ROOT));
                if (ref != null && featureKeys.add("LANGUAGE:" + ref.qid())) {
                    features.add(new FeatureRow("LANGUAGE", ref.qid(), ref.label()));
                }
            }
        }

        Map<String, CreatorPayload> creatorsMap = new LinkedHashMap<>();
        JsonNode createdBy = root.path("created_by");
        if (createdBy.isArray()) {
            for (JsonNode c : createdBy) {
                String cName = c.path("name").asString("").strip();
                if (!cName.isEmpty() && creatorsMap.size() < 4) {
                    long personId = c.path("id").asLong(0);
                    String profile = c.path("profile_path").asString("").strip();
                    if (!POSTER_PATH.matcher(profile).matches()) profile = null;
                    creatorsMap.putIfAbsent(cName.toLowerCase(Locale.ROOT), new CreatorPayload(cName, personId, profile));
                }
            }
        }

        return new ShowPayload(
                tmdbId, mediaType, wikidataQid, title, originalTitle, startYear, endYear,
                seriesStatus, seasonCount, episodeCount, runtime, posterPath,
                imdbId, voteAvg, voteCount, seasons, localizedTitles, features, List.copyOf(creatorsMap.values()));
    }

    private int persistChunk(List<ShowPayload> shows, Set<String> seenQids) {
        Integer count = tx.execute(status -> {
            // 1. Filter out any tmdb_tv_id already present in DB
            List<Integer> tmdbIds = shows.stream().map(ShowPayload::tmdbId).toList();
            Set<Integer> existing = new HashSet<>(jdbc.queryForList(
                    "SELECT tmdb_tv_id FROM series_details WHERE tmdb_tv_id = ANY(?)",
                    Integer.class, (Object) tmdbIds.toArray(Integer[]::new)));
            List<ShowPayload> toInsert = shows.stream()
                    .filter(s -> !existing.contains(s.tmdbId()))
                    .toList();
            if (toInsert.isEmpty()) return 0;

            // 2. Single multi-row INSERT INTO movies via UNNEST returning generated IDs in order!
            int n = toInsert.size();
            String[] qids = new String[n];
            String[] titles = new String[n];
            String[] origTitles = new String[n];
            Integer[] years = new Integer[n];
            Integer[] runtimes = new Integer[n];
            String[] mediaTypes = new String[n];
            for (int i = 0; i < n; i++) {
                ShowPayload s = toInsert.get(i);
                String qid = (s.wikidataQid() != null && seenQids.add(s.wikidataQid())) ? s.wikidataQid() : null;
                qids[i] = qid;
                titles[i] = s.title();
                origTitles[i] = s.originalTitle();
                years[i] = s.startYear();
                runtimes[i] = s.runtime();
                mediaTypes[i] = s.mediaType();
            }

            List<Long> movieIds = jdbc.queryForList("""
                    INSERT INTO movies (wikidata_qid, title, original_title, year, runtime_minutes, media_type)
                    SELECT u.qid, u.title, u.orig_title, u.yr, u.rt, u.mt
                    FROM unnest(?::text[], ?::text[], ?::text[], ?::int[], ?::int[], ?::text[])
                         WITH ORDINALITY AS u(qid, title, orig_title, yr, rt, mt, ord)
                    ORDER BY u.ord
                    RETURNING id
                    """,
                    Long.class, qids, titles, origTitles, years, runtimes, mediaTypes);

            if (movieIds.size() != n) {
                throw new IllegalStateException("Expected " + n + " inserted movie IDs, got " + movieIds.size());
            }

            // 3. Batch insert series_details
            jdbc.batchUpdate("""
                    INSERT INTO series_details (movie_id, tmdb_tv_id, end_year, series_status, season_count, episode_count)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (tmdb_tv_id) DO NOTHING
                    """, new BatchPreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps, int i) throws SQLException {
                    ShowPayload s = toInsert.get(i);
                    ps.setLong(1, movieIds.get(i));
                    ps.setInt(2, s.tmdbId());
                    if (s.endYear() == null) ps.setNull(3, Types.INTEGER); else ps.setInt(3, s.endYear());
                    if (s.seriesStatus() == null) ps.setNull(4, Types.VARCHAR); else ps.setString(4, s.seriesStatus());
                    ps.setInt(5, s.seasonCount());
                    ps.setInt(6, s.episodeCount());
                }
                @Override
                public int getBatchSize() { return n; }
            });

            // 4. Batch insert series_seasons
            List<SeasonInsert> allSeasons = new ArrayList<>();
            List<PosterInsert> allPosters = new ArrayList<>();
            List<VariantInsert> allVariants = new ArrayList<>();
            List<ExtIdInsert> allExtIds = new ArrayList<>();
            List<RatingInsert> allRatings = new ArrayList<>();
            List<FeatureInsert> allFeatures = new ArrayList<>();
            Map<String, CreatorPayload> uniqueCreators = new LinkedHashMap<>();
            List<ShowCreatorLink> creatorLinks = new ArrayList<>();

            for (int i = 0; i < n; i++) {
                long mid = movieIds.get(i);
                ShowPayload s = toInsert.get(i);
                for (SeasonPayload sp : s.seasons()) {
                    allSeasons.add(new SeasonInsert(mid, sp));
                }
                if (s.posterPath() != null) {
                    allPosters.add(new PosterInsert(mid, s.tmdbId(), s.posterPath()));
                }
                for (var e : s.localizedTitles().entrySet()) {
                    allVariants.add(new VariantInsert(mid, e.getKey(), e.getValue()));
                }
                allExtIds.add(new ExtIdInsert(mid, "tmdb_tv", String.valueOf(s.tmdbId())));
                if (s.imdbId() != null) {
                    allExtIds.add(new ExtIdInsert(mid, "imdb", s.imdbId()));
                    if (s.voteAverage() != null && s.voteCount() > 0) {
                        allRatings.add(new RatingInsert(mid, s.imdbId(), s.voteAverage(), s.voteCount()));
                    }
                }
                for (FeatureRow f : s.features()) {
                    allFeatures.add(new FeatureInsert(mid, f.type(), f.qid(), f.label()));
                }
                for (CreatorPayload c : s.creators()) {
                    String key = c.name().toLowerCase(Locale.ROOT);
                    uniqueCreators.putIfAbsent(key, c);
                    creatorLinks.add(new ShowCreatorLink(mid, key));
                }
            }

            if (!allSeasons.isEmpty()) {
                jdbc.batchUpdate("""
                        INSERT INTO series_seasons (movie_id, season_number, title, air_year, episode_count, poster_path)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (movie_id, season_number) DO NOTHING
                        """, new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        SeasonInsert row = allSeasons.get(i);
                        SeasonPayload sp = row.season();
                        ps.setLong(1, row.movieId());
                        ps.setInt(2, sp.seasonNumber());
                        if (sp.title() == null) ps.setNull(3, Types.VARCHAR); else ps.setString(3, sp.title());
                        if (sp.airYear() == null) ps.setNull(4, Types.INTEGER); else ps.setInt(4, sp.airYear());
                        ps.setInt(5, sp.episodeCount());
                        if (sp.posterPath() == null) ps.setNull(6, Types.VARCHAR); else ps.setString(6, sp.posterPath());
                    }
                    @Override
                    public int getBatchSize() { return allSeasons.size(); }
                });
            }

            if (!allPosters.isEmpty()) {
                jdbc.batchUpdate("""
                        INSERT INTO movie_posters (movie_id, provider, tmdb_id, poster_path)
                        VALUES (?, 'tmdb', ?, ?)
                        ON CONFLICT (movie_id) DO NOTHING
                        """, new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        PosterInsert p = allPosters.get(i);
                        ps.setLong(1, p.movieId());
                        ps.setLong(2, p.tmdbId());
                        ps.setString(3, p.posterPath());
                    }
                    @Override
                    public int getBatchSize() { return allPosters.size(); }
                });
            }

            if (!allVariants.isEmpty()) {
                jdbc.batchUpdate("""
                        INSERT INTO movie_title_variants (movie_id, language_tag, title)
                        VALUES (?, ?, ?)
                        ON CONFLICT (movie_id, language_tag, title) DO NOTHING
                        """, new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        VariantInsert v = allVariants.get(i);
                        ps.setLong(1, v.movieId());
                        ps.setString(2, v.tag());
                        ps.setString(3, v.title());
                    }
                    @Override
                    public int getBatchSize() { return allVariants.size(); }
                });
            }

            if (!allExtIds.isEmpty()) {
                jdbc.batchUpdate("""
                        INSERT INTO movie_external_ids (movie_id, provider, external_id)
                        VALUES (?, ?, ?)
                        ON CONFLICT (provider, external_id) DO NOTHING
                        """, new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        ExtIdInsert e = allExtIds.get(i);
                        ps.setLong(1, e.movieId());
                        ps.setString(2, e.provider());
                        ps.setString(3, e.externalId());
                    }
                    @Override
                    public int getBatchSize() { return allExtIds.size(); }
                });
            }

            if (!allRatings.isEmpty()) {
                jdbc.batchUpdate("""
                        INSERT INTO movie_imdb_ratings (movie_id, imdb_id, average_rating, num_votes)
                        VALUES (?, ?, ?, ?)
                        ON CONFLICT (movie_id) DO NOTHING
                        """, new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        RatingInsert r = allRatings.get(i);
                        ps.setLong(1, r.movieId());
                        ps.setString(2, r.imdbId());
                        ps.setBigDecimal(3, r.avg());
                        ps.setInt(4, r.votes());
                    }
                    @Override
                    public int getBatchSize() { return allRatings.size(); }
                });
            }

            if (!allFeatures.isEmpty()) {
                jdbc.batchUpdate("""
                        INSERT INTO movie_features (movie_id, feature_type, wikidata_qid, label)
                        VALUES (?, ?, ?, ?)
                        ON CONFLICT (movie_id, feature_type, wikidata_qid) DO NOTHING
                        """, new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        FeatureInsert f = allFeatures.get(i);
                        ps.setLong(1, f.movieId());
                        ps.setString(2, f.type());
                        ps.setString(3, f.qid());
                        ps.setString(4, f.label());
                    }
                    @Override
                    public int getBatchSize() { return allFeatures.size(); }
                });
            }

            // 5. Batch resolve/create directors + link movie_directors + save director_portraits
            if (!uniqueCreators.isEmpty()) {
                String[] lowerNames = uniqueCreators.keySet().toArray(String[]::new);
                Map<String, Long> dirIdByLower = new HashMap<>();
                jdbc.query("""
                        SELECT id, lower(display_name) AS lname
                        FROM directors
                        WHERE lower(display_name) = ANY(?::text[])
                        """,
                        rs -> { dirIdByLower.putIfAbsent(rs.getString("lname"), rs.getLong("id")); },
                        (Object) lowerNames);

                List<String> missingDisplayNames = new ArrayList<>();
                List<String> missingLowerKeys = new ArrayList<>();
                for (var e : uniqueCreators.entrySet()) {
                    if (!dirIdByLower.containsKey(e.getKey())) {
                        missingLowerKeys.add(e.getKey());
                        missingDisplayNames.add(e.getValue().name());
                    }
                }
                if (!missingDisplayNames.isEmpty()) {
                    List<Long> newDirIds = jdbc.queryForList("""
                            INSERT INTO directors (display_name)
                            SELECT u.dname
                            FROM unnest(?::text[]) WITH ORDINALITY AS u(dname, ord)
                            ORDER BY u.ord
                            RETURNING id
                            """,
                            Long.class, (Object) missingDisplayNames.toArray(String[]::new));
                    for (int i = 0; i < Math.min(missingLowerKeys.size(), newDirIds.size()); i++) {
                        dirIdByLower.put(missingLowerKeys.get(i), newDirIds.get(i));
                    }
                }

                List<long[]> mdPairs = new ArrayList<>();
                for (ShowCreatorLink link : creatorLinks) {
                    Long did = dirIdByLower.get(link.creatorKey());
                    if (did != null) mdPairs.add(new long[] { link.movieId(), did });
                }
                if (!mdPairs.isEmpty()) {
                    jdbc.batchUpdate("""
                            INSERT INTO movie_directors (movie_id, director_id)
                            VALUES (?, ?)
                            ON CONFLICT (movie_id, director_id) DO NOTHING
                            """, new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ps.setLong(1, mdPairs.get(i)[0]);
                            ps.setLong(2, mdPairs.get(i)[1]);
                        }
                        @Override
                        public int getBatchSize() { return mdPairs.size(); }
                    });
                }

                List<PortraitInsert> portraits = new ArrayList<>();
                for (var e : uniqueCreators.entrySet()) {
                    CreatorPayload c = e.getValue();
                    Long did = dirIdByLower.get(e.getKey());
                    if (did != null && c.tmdbPersonId() > 0 && c.profilePath() != null) {
                        portraits.add(new PortraitInsert(did, c.tmdbPersonId(), c.profilePath()));
                    }
                }
                if (!portraits.isEmpty()) {
                    jdbc.batchUpdate("""
                            INSERT INTO director_portraits (director_id, provider, tmdb_person_id, profile_path)
                            VALUES (?, 'tmdb', ?, ?)
                            ON CONFLICT (director_id) DO NOTHING
                            """, new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            PortraitInsert p = portraits.get(i);
                            ps.setLong(1, p.directorId());
                            ps.setLong(2, p.tmdbPersonId());
                            ps.setString(3, p.profilePath());
                        }
                        @Override
                        public int getBatchSize() { return portraits.size(); }
                    });
                }
            }

            return n;
        });
        return count == null ? 0 : count;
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
    private record FeatureRef(String qid, String label) {}
    private record FeatureRow(String type, String qid, String label) {}
    private record CreatorPayload(String name, long tmdbPersonId, String profilePath) {}
    private record SeasonPayload(int seasonNumber, String title, Integer airYear, int episodeCount, String posterPath) {}
    private record ShowPayload(
            int tmdbId, String mediaType, String wikidataQid, String title, String originalTitle,
            Integer startYear, Integer endYear, String seriesStatus,
            int seasonCount, int episodeCount, Integer runtime, String posterPath,
            String imdbId, BigDecimal voteAverage, int voteCount,
            List<SeasonPayload> seasons, Map<String, String> localizedTitles,
            List<FeatureRow> features, List<CreatorPayload> creators) {}

    private record SeasonInsert(long movieId, SeasonPayload season) {}
    private record PosterInsert(long movieId, long tmdbId, String posterPath) {}
    private record VariantInsert(long movieId, String tag, String title) {}
    private record ExtIdInsert(long movieId, String provider, String externalId) {}
    private record RatingInsert(long movieId, String imdbId, BigDecimal avg, int votes) {}
    private record FeatureInsert(long movieId, String type, String qid, String label) {}
    private record ShowCreatorLink(long movieId, String creatorKey) {}
    private record PortraitInsert(long directorId, long tmdbPersonId, String profilePath) {}
}
