package com.afterframe.backend.catalog;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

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
@Profile("wikidata-director-aliases")
class WikidataDirectorAliasImport implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(WikidataDirectorAliasImport.class);
    private static final String DEFAULT_ENDPOINT = "https://www.wikidata.org/w/api.php";
    private static final String USER_AGENT = "AfterFrameCatalogImporter/1.0 (https://afterframefilm.com)";
    private static final List<String> LANGUAGES = List.of("en", "zh", "zh-hans", "zh-hant", "zh-cn", "zh-tw", "zh-hk", "ja", "es");
    private static final String LANGUAGES_PARAM = String.join("%7C", LANGUAGES);
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final int BATCH_SIZE = 50;
    private static final int MAX_RETRIES = 4;
    private static final int MAX_ALIAS_LENGTH = 160;

    private final JdbcTemplate jdbc;
    private final Environment environment;
    private final JsonMapper json = JsonMapper.builder().build();

    WikidataDirectorAliasImport(JdbcTemplate jdbc, Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments arguments) throws Exception {
        if (!environment.matchesProfiles("local-db")) {
            throw new IllegalArgumentException("Enable local-db with the wikidata-director-aliases profile.");
        }
        boolean onlyMissing = arguments.containsOption("only-missing");
        int limit = parseIntOption(arguments, "limit", Integer.MAX_VALUE, 1, Integer.MAX_VALUE);
        String endpoint = arguments.containsOption("endpoint") && !arguments.getOptionValues("endpoint").isEmpty()
                ? arguments.getOptionValues("endpoint").getFirst().strip()
                : DEFAULT_ENDPOINT;
        Summary summary = importAliases(endpoint, onlyMissing, limit);
        LOG.info("Director multilingual alias import complete: {} directors processed, {} variants stored, {} batches failed.",
                summary.directorsProcessed(), summary.variantsInserted(), summary.failedBatches());
    }

    Summary importAliases(String endpoint, boolean onlyMissing, int limit) throws Exception {
        String sql = onlyMissing
                ? """
                  SELECT d.id, d.wikidata_qid, d.display_name
                  FROM directors d
                  WHERE d.wikidata_qid IS NOT NULL
                    AND NOT EXISTS (SELECT 1 FROM director_name_variants v WHERE v.director_id = d.id)
                  ORDER BY d.id
                  LIMIT ?
                  """
                : """
                  SELECT d.id, d.wikidata_qid, d.display_name
                  FROM directors d
                  WHERE d.wikidata_qid IS NOT NULL
                  ORDER BY d.id
                  LIMIT ?
                  """;
        List<DirectorRow> rows = jdbc.query(sql, (rs, idx) -> new DirectorRow(
                rs.getLong("id"), rs.getString("wikidata_qid"), rs.getString("display_name")), limit);
        LOG.info("Loaded {} directors with Wikidata QIDs (onlyMissing={}).", rows.size(), onlyMissing);
        if (rows.isEmpty()) {
            return new Summary(0, 0, 0);
        }

        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        int processed = 0;
        int totalVariants = 0;
        int failedBatches = 0;
        try {
            for (int start = 0; start < rows.size(); start += BATCH_SIZE) {
                List<DirectorRow> batch = rows.subList(start, Math.min(start + BATCH_SIZE, rows.size()));
                Map<String, DirectorRow> byQid = new LinkedHashMap<>();
                for (DirectorRow row : batch) {
                    byQid.put(row.qid(), row);
                }
                JsonNode entities;
                try {
                    entities = fetchBatch(http, endpoint, List.copyOf(byQid.keySet()));
                } catch (Exception failure) {
                    failedBatches++;
                    LOG.warn("Skipping batch starting at {} due to Wikidata error: {}", start, failure.getMessage());
                    continue;
                }
                List<VariantRow> toInsert = new ArrayList<>();
                for (DirectorRow dir : batch) {
                    JsonNode entity = entities.path(dir.qid());
                    Set<VariantRow> variants = extractVariants(dir, entity);
                    toInsert.addAll(variants);
                }
                if (!toInsert.isEmpty()) {
                    upsertVariants(toInsert);
                    totalVariants += toInsert.size();
                }
                processed += batch.size();
                if (processed % 500 == 0 || processed == rows.size()) {
                    LOG.info("Processed {}/{} directors ({} multilingual name variants queued).",
                            processed, rows.size(), totalVariants);
                }
                Thread.sleep(300);
            }
        } finally {
            http.close();
        }
        return new Summary(processed, totalVariants, failedBatches);
    }

    static Set<VariantRow> extractVariants(DirectorRow dir, JsonNode entity) {
        Set<VariantRow> out = new LinkedHashSet<>();
        addVariant(out, dir.id(), "en", dir.displayName());
        if (entity != null && entity.isObject() && !entity.has("missing")) {
            JsonNode labels = entity.path("labels");
            if (labels.isObject()) {
                for (String lang : LANGUAGES) {
                    String value = labels.path(lang).path("value").stringValue("").strip();
                    addVariant(out, dir.id(), lang, value);
                }
            }
            JsonNode aliases = entity.path("aliases");
            if (aliases.isObject()) {
                for (String lang : LANGUAGES) {
                    JsonNode list = aliases.path(lang);
                    if (list.isArray()) {
                        for (JsonNode item : list) {
                            String value = item.path("value").stringValue("").strip();
                            addVariant(out, dir.id(), lang, value);
                        }
                    }
                }
            }
        }
        return out;
    }

    private static void addVariant(Set<VariantRow> out, long directorId, String lang, String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_ALIAS_LENGTH) {
            return;
        }
        String cleaned = raw.strip();
        out.add(new VariantRow(directorId, lang, cleaned));
        if ("en".equals(lang) || "es".equals(lang)) {
            String ascii = foldAccents(cleaned);
            if (!ascii.isBlank() && !ascii.equalsIgnoreCase(cleaned)) {
                out.add(new VariantRow(directorId, "ascii", ascii));
            }
        }
    }

    static String foldAccents(String input) {
        String decomposed = Normalizer.normalize(input, Normalizer.Form.NFD);
        return COMBINING_MARKS.matcher(decomposed).replaceAll("").strip();
    }

    private JsonNode fetchBatch(HttpClient http, String endpoint, List<String> qids) throws IOException, InterruptedException {
        String ids = String.join("%7C", qids);
        URI uri = URI.create(endpoint + "?action=wbgetentities&format=json&maxlag=5&props=labels%7Caliases&languages="
                + LANGUAGES_PARAM + "&ids=" + ids);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Encoding", "gzip")
                .timeout(Duration.ofSeconds(20))
                .build();
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
                int status = response.statusCode();
                if (status == 200) {
                    JsonNode root = parseJson(response);
                    if (root.path("entities").isObject() && root.path("error").isMissingNode()) {
                        return root.path("entities");
                    }
                } else if (status != 429 && status < 500) {
                    throw new IOException("HTTP " + status);
                }
            } catch (IOException ex) {
                if (attempt == MAX_RETRIES) throw ex;
            }
            Thread.sleep(Duration.ofSeconds(2L * attempt));
        }
        throw new IOException("Wikidata batch failed after retries.");
    }

    private JsonNode parseJson(HttpResponse<byte[]> response) throws IOException {
        byte[] body = response.body();
        String encoding = response.headers().firstValue("Content-Encoding").orElse("").toLowerCase(Locale.ROOT);
        if ("gzip".equals(encoding)) {
            try (var in = new GZIPInputStream(new ByteArrayInputStream(body))) {
                return json.readTree(in.readAllBytes());
            }
        }
        return json.readTree(body);
    }

    private void upsertVariants(List<VariantRow> rows) {
        jdbc.batchUpdate("""
                INSERT INTO director_name_variants (director_id, language_tag, name)
                VALUES (?, ?, ?)
                ON CONFLICT (director_id, language_tag, name) DO NOTHING
                """, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                VariantRow row = rows.get(i);
                ps.setLong(1, row.directorId());
                ps.setString(2, row.languageTag());
                ps.setString(3, row.name());
            }

            @Override
            public int getBatchSize() {
                return rows.size();
            }
        });
    }

    private static int parseIntOption(ApplicationArguments args, String name, int fallback, int min, int max) {
        if (!args.containsOption(name) || args.getOptionValues(name).isEmpty()) return fallback;
        int parsed = Integer.parseInt(args.getOptionValues(name).getFirst().strip());
        if (parsed < min || parsed > max) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        }
        return parsed;
    }

    record DirectorRow(long id, String qid, String displayName) {}
    record VariantRow(long directorId, String languageTag, String name) {}
    record Summary(int directorsProcessed, int variantsInserted, int failedBatches) {}
}
