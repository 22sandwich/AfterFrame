package com.afterframe.backend.catalog;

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
    private static final int MAX_FILMS = 10;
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
        List<String> option = arguments.getOptionValues("film-qids");
        if (option == null || option.size() != 1) {
            throw new IllegalArgumentException("Pass one --film-qids=QID,QID argument.");
        }
        List<String> qids = Arrays.stream(option.getFirst().split(",", -1))
                .map(String::strip).distinct().sorted().toList();
        if (qids.size() > MAX_FILMS || qids.stream().anyMatch(qid -> !WikidataFilm.QID.matcher(qid).matches())) {
            throw new IllegalArgumentException("Pass 1 to " + MAX_FILMS + " valid Wikidata film QIDs.");
        }

        try (WikidataClient client = new WikidataClient(userAgent)) {
            var movieItems = client.fetch(qids);
            List<WikidataFilm> films = qids.stream()
                    .map(qid -> WikidataFilm.from(qid, movieItems.get(qid).data())).toList();
            List<String> directorQids = films.stream().flatMap(film -> film.directors().stream())
                    .distinct().sorted().toList();
            var directorItems = client.fetch(directorQids);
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
            log.info("Imported {} Wikidata film(s) and {} director(s).", films.size(), names.size());
        }
    }

    private long saveDirector(String qid, String name, Instant retrievedAt) {
        if (!saveSource(qid, retrievedAt)) {
            return jdbc.queryForObject("SELECT id FROM directors WHERE wikidata_qid = ?", Long.class, qid);
        }
        return jdbc.queryForObject("""
                INSERT INTO directors (wikidata_qid, display_name) VALUES (?, ?)
                ON CONFLICT (wikidata_qid) DO UPDATE SET display_name = EXCLUDED.display_name
                RETURNING id
                """, Long.class, qid, name);
    }

    private void saveMovie(WikidataFilm film, Map<String, Long> directorIds, Instant retrievedAt) {
        if (!saveSource(film.qid(), retrievedAt)) {
            return;
        }
        long id = jdbc.queryForObject("""
                INSERT INTO movies (wikidata_qid, title, original_title, year, runtime_minutes) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (wikidata_qid) DO UPDATE SET title = EXCLUDED.title,
                    original_title = EXCLUDED.original_title, year = EXCLUDED.year,
                    runtime_minutes = EXCLUDED.runtime_minutes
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
