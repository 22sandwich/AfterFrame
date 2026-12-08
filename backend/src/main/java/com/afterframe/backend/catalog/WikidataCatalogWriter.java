package com.afterframe.backend.catalog;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

final class WikidataCatalogWriter {
    private final JdbcTemplate jdbc;

    WikidataCatalogWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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

    boolean saveMovie(WikidataFilm film, Map<String, Long> directorIds, Instant retrievedAt) {
        if (!saveSource(film.qid(), retrievedAt)) {
            return false;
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
        return true;
    }

    private boolean saveSource(String qid, Instant retrievedAt) {
        return jdbc.update("""
                INSERT INTO wikidata_catalog_sources (qid, retrieved_at) VALUES (?, ?)
                ON CONFLICT (qid) DO UPDATE SET retrieved_at = EXCLUDED.retrieved_at
                WHERE wikidata_catalog_sources.retrieved_at <= EXCLUDED.retrieved_at
                """, qid, OffsetDateTime.ofInstant(retrievedAt, ZoneOffset.UTC)) > 0;
    }
}
