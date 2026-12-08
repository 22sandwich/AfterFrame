package com.afterframe.backend.catalog;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Component
@Profile("wikidata-features-import")
final class WikidataFeatureEnrichment implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(WikidataFeatureEnrichment.class);
    private static final int DEFAULT_BATCH_SIZE = 50;
    private static final int MAX_CAST_PER_FILM = 5;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Environment environment;
    private final String userAgent;

    WikidataFeatureEnrichment(JdbcTemplate jdbc, TransactionTemplate transactions, Environment environment,
                              @Value("${afterframe.wikidata.user-agent:}") String userAgent) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.environment = environment;
        this.userAgent = userAgent;
    }

    @Override
    public void run(ApplicationArguments arguments) throws Exception {
        if (!environment.matchesProfiles("local-db")) {
            throw new IllegalArgumentException("Enable local-db with the wikidata-features-import profile.");
        }
        boolean onlyMissing = !arguments.containsOption("refresh-all");
        int batchSize = parseBatchSize(arguments);
        try (WikidataClient client = new WikidataClient(userAgent)) {
            Summary summary = enrich(client, onlyMissing, batchSize);
            log.info("Enriched {} catalog films with {} Wikidata feature links.",
                    summary.filmsProcessed(), summary.featuresStored());
        }
    }

    Summary enrich(WikidataClient client, boolean onlyMissing, int batchSize) throws IOException, InterruptedException {
        String sql = onlyMissing
                ? """
                  SELECT m.id, m.wikidata_qid FROM movies m
                  WHERE m.wikidata_qid IS NOT NULL
                    AND NOT EXISTS (SELECT 1 FROM movie_features f WHERE f.movie_id = m.id)
                  ORDER BY m.id
                  """
                : "SELECT id, wikidata_qid FROM movies WHERE wikidata_qid IS NOT NULL ORDER BY id";
        List<CatalogFilm> films = jdbc.query(sql, (row, idx) ->
                new CatalogFilm(row.getLong("id"), row.getString("wikidata_qid")));
        if (films.isEmpty()) {
            return new Summary(0, 0);
        }

        Map<String, String> labelCache = new HashMap<>();
        int storedFeatures = 0;
        for (int start = 0; start < films.size(); start += batchSize) {
            List<CatalogFilm> batch = films.subList(start, Math.min(start + batchSize, films.size()));
            List<String> qids = batch.stream().map(CatalogFilm::qid).toList();
            Map<String, WikidataClient.Entity> claimsByQid = client.fetchClaims(qids);

            Map<Long, List<FeatureRef>> extractedByMovie = new LinkedHashMap<>();
            Set<String> unresolvedLabels = new LinkedHashSet<>();
            for (CatalogFilm film : batch) {
                JsonNode item = claimsByQid.get(film.qid()).data();
                List<FeatureRef> refs = extractFeatures(item);
                extractedByMovie.put(film.id(), refs);
                for (FeatureRef ref : refs) {
                    if (!labelCache.containsKey(ref.qid())) {
                        unresolvedLabels.add(ref.qid());
                    }
                }
            }

            if (!unresolvedLabels.isEmpty()) {
                Map<String, WikidataClient.Entity> labels = client.fetchLabels(List.copyOf(unresolvedLabels));
                for (var entry : labels.entrySet()) {
                    String label = WikidataFilm.entityLabel(entry.getValue().data());
                    labelCache.put(entry.getKey(), label == null ? "" : label);
                }
            }

            List<FeatureRow> batchRows = new ArrayList<>();
            Long[] movieIds = extractedByMovie.keySet().toArray(Long[]::new);
            for (var entry : extractedByMovie.entrySet()) {
                long movieId = entry.getKey();
                for (FeatureRef ref : entry.getValue()) {
                    String label = labelCache.getOrDefault(ref.qid(), "");
                    if (!label.isBlank()) {
                        batchRows.add(new FeatureRow(movieId, ref.type(), ref.qid(), label));
                    }
                }
            }

            transactions.executeWithoutResult(status -> {
                jdbc.update(connection -> {
                    var ps = connection.prepareStatement("DELETE FROM movie_features WHERE movie_id = ANY(?)");
                    ps.setArray(1, connection.createArrayOf("bigint", movieIds));
                    return ps;
                });
                if (!batchRows.isEmpty()) {
                    jdbc.batchUpdate("""
                            INSERT INTO movie_features (movie_id, feature_type, wikidata_qid, label)
                            VALUES (?, ?, ?, ?)
                            ON CONFLICT (movie_id, feature_type, wikidata_qid) DO UPDATE SET label = EXCLUDED.label
                            """, batchRows, 500, (ps, row) -> {
                        ps.setLong(1, row.movieId());
                        ps.setString(2, row.type());
                        ps.setString(3, row.qid());
                        ps.setString(4, row.label());
                    });
                }
            });
            storedFeatures += batchRows.size();
            log.info("Enriched {} of {} catalog films ({} feature links so far).",
                    Math.min(start + batchSize, films.size()), films.size(), storedFeatures);
        }
        return new Summary(films.size(), storedFeatures);
    }

    static List<FeatureRef> extractFeatures(JsonNode item) {
        List<FeatureRef> refs = new ArrayList<>();
        for (String qid : WikidataFilm.itemIds(item, "P136")) refs.add(new FeatureRef("GENRE", qid));
        for (String qid : WikidataFilm.itemIds(item, "P495")) refs.add(new FeatureRef("COUNTRY", qid));
        for (String qid : WikidataFilm.itemIds(item, "P364")) refs.add(new FeatureRef("LANGUAGE", qid));
        for (String qid : WikidataFilm.itemIds(item, "P58")) refs.add(new FeatureRef("WRITER", qid));
        for (String qid : WikidataFilm.orderedItemIds(item, "P161", MAX_CAST_PER_FILM)) {
            refs.add(new FeatureRef("CAST", qid));
        }
        return refs;
    }

    private static int parseBatchSize(ApplicationArguments arguments) {
        List<String> values = arguments.getOptionValues("batch-size");
        if (values == null) {
            return DEFAULT_BATCH_SIZE;
        }
        if (values.size() == 1 && values.getFirst().matches("[1-9][0-9]?")) {
            int parsed = Integer.parseInt(values.getFirst());
            if (parsed <= DEFAULT_BATCH_SIZE) {
                return parsed;
            }
        }
        throw new IllegalArgumentException("Pass --batch-size=1 through " + DEFAULT_BATCH_SIZE + " once.");
    }

    private record CatalogFilm(long id, String qid) {}
    private record FeatureRow(long movieId, String type, String qid, String label) {}
    record FeatureRef(String type, String qid) {}
    record Summary(int filmsProcessed, int featuresStored) {}
}
