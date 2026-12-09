package com.afterframe.backend.catalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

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

@Component
@Profile("wikidata-import")
final class WikidataImport implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(WikidataImport.class);
    private static final int FILMS_PER_BATCH = 10;
    private static final int MAX_MANIFEST_BATCH_SIZE = 50;
    private final JdbcTemplate jdbc;
    private final WikidataCatalogWriter writer;
    private final TransactionTemplate transactions;
    private final Environment environment;
    private final String userAgent;

    WikidataImport(JdbcTemplate jdbc, TransactionTemplate transactions, Environment environment,
                   @Value("${afterframe.wikidata.user-agent:}") String userAgent) {
        this.jdbc = jdbc;
        this.writer = new WikidataCatalogWriter(jdbc);
        this.transactions = transactions;
        this.environment = environment;
        this.userAgent = userAgent;
    }

    @Override
    public void run(ApplicationArguments arguments) throws Exception {
        if (!environment.matchesProfiles("local-db")) {
            throw new IllegalArgumentException("Enable local-db with the wikidata-import profile.");
        }
        List<String> requested = loadQids(arguments);
        List<String> qids = arguments.containsOption("only-missing")
                ? filterMissing(requested)
                : requested;
        if (qids.isEmpty()) {
            log.info("All {} requested Wikidata films are already present in the catalog.", requested.size());
            return;
        }
        if (qids.size() < requested.size()) {
            log.info("Skipping {} existing films; importing {} missing Wikidata films.",
                    requested.size() - qids.size(), qids.size());
        }
        int batchSize = manifestBatchSize(arguments);
        boolean skipInvalid = arguments.containsOption("skip-invalid");
        int skippedInvalid = 0;
        try (WikidataClient client = new WikidataClient(userAgent)) {
            for (int start = 0; start < qids.size(); start += batchSize) {
                int end = Math.min(start + batchSize, qids.size());
                List<String> batch = qids.subList(start, end);
                try {
                    skippedInvalid += importBatch(client, batch, skipInvalid);
                } catch (IOException | RuntimeException failure) {
                    log.error("Stopped import after {} of {} requested films. Batch QIDs: {}.", start, qids.size(), batch);
                    throw failure;
                }
                if (end % 500 == 0 || end == qids.size() || end <= 100) {
                    log.info("Processed {} of {} requested Wikidata films ({} skipped invalid).",
                            end, qids.size(), skippedInvalid);
                }
            }
        }
    }

    List<String> filterMissing(List<String> requested) {
        Set<String> existing = new HashSet<>(
                jdbc.queryForList("SELECT wikidata_qid FROM movies WHERE wikidata_qid IS NOT NULL", String.class));
        return requested.stream().filter(qid -> !existing.contains(qid)).toList();
    }

    static int manifestBatchSize(ApplicationArguments arguments) {
        List<String> values = arguments.getOptionValues("film-batch-size");
        if (values == null) {
            return FILMS_PER_BATCH;
        }
        if (arguments.containsOption("film-qids-file") && values.size() == 1
                && values.getFirst().matches("[1-9][0-9]?")) {
            int size = Integer.parseInt(values.getFirst());
            if (size <= MAX_MANIFEST_BATCH_SIZE) {
                return size;
            }
        }
        throw new IllegalArgumentException("Pass --film-batch-size=1 through "
                + MAX_MANIFEST_BATCH_SIZE + " once with --film-qids-file.");
    }

    static List<String> loadQids(ApplicationArguments arguments) throws IOException {
        List<String> inline = arguments.getOptionValues("film-qids");
        List<String> file = arguments.getOptionValues("film-qids-file");
        if ((inline == null) == (file == null) || (inline != null && inline.size() != 1)
                || (file != null && file.size() != 1)) {
            throw new IllegalArgumentException("Pass either --film-qids=QID,QID or --film-qids-file=PATH once.");
        }
        List<String> entries = inline != null ? Arrays.asList(inline.getFirst().split(",", -1))
                : Files.readAllLines(Path.of(file.getFirst())).stream().map(line -> line.split("#", 2)[0].strip())
                        .filter(line -> !line.isEmpty()).toList();
        List<String> qids = entries.stream().map(String::strip).distinct().sorted().toList();
        if (qids.isEmpty() || qids.stream().anyMatch(qid -> !WikidataFilm.QID.matcher(qid).matches())) {
            throw new IllegalArgumentException("Pass at least one valid Wikidata film QID.");
        }
        if (inline != null && qids.size() > FILMS_PER_BATCH) {
            throw new IllegalArgumentException("Pass up to " + FILMS_PER_BATCH + " inline QIDs or use --film-qids-file.");
        }
        return qids;
    }

    private int importBatch(WikidataClient client, List<String> qids, boolean skipInvalid)
            throws IOException, InterruptedException {
        var movieItems = skipInvalid ? client.fetchLenient(qids) : client.fetch(qids);
        List<WikidataFilm> films = new java.util.ArrayList<>(qids.size());
        int skipped = 0;
        for (String qid : qids) {
            var item = movieItems.get(qid);
            if (item == null) {
                if (skipInvalid) {
                    skipped++;
                    continue;
                }
                throw new IllegalArgumentException("Wikidata item " + qid + " was not returned.");
            }
            try {
                films.add(WikidataFilm.from(qid, item.data()));
            } catch (IllegalArgumentException invalid) {
                if (skipInvalid) {
                    skipped++;
                    log.debug("Skipping invalid Wikidata film {}: {}", qid, invalid.getMessage());
                    continue;
                }
                throw invalid;
            }
        }
        if (films.isEmpty()) {
            return skipped;
        }
        List<String> directorQids = films.stream().flatMap(film -> film.directors().stream())
                .distinct().sorted().toList();
        var directorItems = skipInvalid ? client.fetchDirectorLabelsLenient(directorQids)
                : client.fetchDirectorLabels(directorQids);
        Map<String, String> names = new TreeMap<>();
        directorItems.forEach((qid, item) -> {
            try {
                names.put(qid, WikidataFilm.directorName(qid, item.data()));
            } catch (IllegalArgumentException invalidDirector) {
                if (!skipInvalid) {
                    throw invalidDirector;
                }
                log.debug("Skipping unlabeled Wikidata director {}: {}", qid, invalidDirector.getMessage());
            }
        });

        Map<String, java.time.Instant> movieRetrievedAt = new HashMap<>();
        films.forEach(film -> movieRetrievedAt.put(film.qid(), movieItems.get(film.qid()).retrievedAt()));
        Map<String, java.time.Instant> directorRetrievedAt = new HashMap<>();
        names.keySet().forEach(qid -> directorRetrievedAt.put(qid, directorItems.get(qid).retrievedAt()));

        transactions.executeWithoutResult(status ->
                writer.saveBatch(films, movieRetrievedAt, names, directorRetrievedAt));
        return skipped;
    }
}
