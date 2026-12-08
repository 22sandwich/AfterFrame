package com.afterframe.backend.catalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    private final TransactionTemplate transactions;
    private final Environment environment;
    private final String userAgent;

    WikidataImport(JdbcTemplate jdbc, TransactionTemplate transactions, Environment environment,
                   @Value("${afterframe.wikidata.user-agent:}") String userAgent) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.environment = environment;
        this.userAgent = userAgent;
    }

    @Override
    public void run(ApplicationArguments arguments) throws Exception {
        if (!environment.matchesProfiles("local-db")) {
            throw new IllegalArgumentException("Enable local-db with the wikidata-import profile.");
        }
        List<String> qids = loadQids(arguments);
        int batchSize = manifestBatchSize(arguments);
        try (WikidataClient client = new WikidataClient(userAgent)) {
            for (int start = 0; start < qids.size(); start += batchSize) {
                int end = Math.min(start + batchSize, qids.size());
                List<String> batch = qids.subList(start, end);
                try {
                    importBatch(client, batch);
                } catch (IOException | RuntimeException failure) {
                    log.error("Stopped import after {} of {} requested films. Batch QIDs: {}.", start, qids.size(), batch);
                    throw failure;
                }
                log.info("Processed {} of {} requested Wikidata films.", end, qids.size());
            }
        }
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

    private void importBatch(WikidataClient client, List<String> qids) throws IOException, InterruptedException {
        var movieItems = client.fetch(qids);
        List<WikidataFilm> films = qids.stream()
                .map(qid -> WikidataFilm.from(qid, movieItems.get(qid).data())).toList();
        List<String> directorQids = films.stream().flatMap(film -> film.directors().stream())
                .distinct().sorted().toList();
        var directorItems = client.fetchDirectorLabels(directorQids);
        Map<String, String> names = new TreeMap<>();
        directorItems.forEach((qid, item) -> names.put(qid, WikidataFilm.directorName(qid, item.data())));

        transactions.executeWithoutResult(status -> {
            Map<String, Long> directorIds = new HashMap<>();
            names.forEach((qid, name) -> directorIds.put(qid,
                    saveDirector(qid, name, directorItems.get(qid).retrievedAt())));
            for (WikidataFilm film : films) {
                saveMovie(film, directorIds, movieItems.get(film.qid()).retrievedAt());
            }
        });
    }

    long saveDirector(String qid, String name, Instant retrievedAt) {
        if (!saveSource(qid, retrievedAt)) {
            return jdbc.queryForObject("SELECT id FROM directors WHERE wikidata_qid = ?", Long.class, qid);
        }
        return jdbc.queryForObject("""
                INSERT INTO directors (wikidata_qid, display_name) VALUES (?, ?)
                ON CONFLICT (wikidata_qid) DO UPDATE SET display_name =
                    CASE WHEN 'name' = ANY(directors.editorial_fields) THEN directors.display_name ELSE EXCLUDED.display_name END
                RETURNING id
                """, Long.class, qid, name);
    }

    void saveMovie(WikidataFilm film, Map<String, Long> directorIds, Instant retrievedAt) {
        if (!saveSource(film.qid(), retrievedAt)) {
            return;
        }
        long id = jdbc.queryForObject("""
                INSERT INTO movies (wikidata_qid, title, original_title, year, runtime_minutes) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (wikidata_qid) DO UPDATE SET
                    title = CASE WHEN 'title' = ANY(movies.editorial_fields) THEN movies.title ELSE EXCLUDED.title END,
                    original_title = CASE WHEN 'originalTitle' = ANY(movies.editorial_fields)
                        THEN movies.original_title ELSE EXCLUDED.original_title END,
                    year = CASE WHEN 'year' = ANY(movies.editorial_fields) THEN movies.year ELSE EXCLUDED.year END,
                    runtime_minutes = CASE WHEN 'runtimeMinutes' = ANY(movies.editorial_fields)
                        THEN movies.runtime_minutes ELSE EXCLUDED.runtime_minutes END
                RETURNING id
                """, Long.class, film.qid(), film.title(), film.originalTitle(), film.year(), film.runtime());
        jdbc.update("DELETE FROM movie_directors WHERE movie_id = ?", id);
        for (String qid : film.directors()) {
            jdbc.update("INSERT INTO movie_directors (movie_id, director_id) VALUES (?, ?)", id, directorIds.get(qid));
        }
        jdbc.update("DELETE FROM movie_title_variants WHERE movie_id = ?", id);
        for (var variant : film.variants()) {
            jdbc.update("INSERT INTO movie_title_variants (movie_id, language_tag, title) VALUES (?, ?, ?)",
                    id, variant.language(), variant.title());
        }
        jdbc.update("DELETE FROM movie_external_ids WHERE movie_id = ? AND provider = 'imdb'", id);
        for (String imdbId : film.imdbIds()) {
            int rows = jdbc.update("""
                    INSERT INTO movie_external_ids (movie_id, provider, external_id) VALUES (?, 'imdb', ?)
                    ON CONFLICT (provider, external_id) DO NOTHING
                    """, id, imdbId);
            if (rows == 0) {
                throw new IllegalStateException("IMDb identifier " + imdbId + " is already assigned to another film.");
            }
        }
    }

    private boolean saveSource(String qid, Instant retrievedAt) {
        return jdbc.update("""
                INSERT INTO wikidata_catalog_sources (qid, retrieved_at) VALUES (?, ?)
                ON CONFLICT (qid) DO UPDATE SET retrieved_at = EXCLUDED.retrieved_at
                WHERE wikidata_catalog_sources.retrieved_at <= EXCLUDED.retrieved_at
                """, qid, OffsetDateTime.ofInstant(retrievedAt, ZoneOffset.UTC)) > 0;
    }
}
