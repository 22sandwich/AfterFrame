package com.afterframe.backend.catalog;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.BatchPreparedStatementSetter;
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

    void saveBatch(List<WikidataFilm> films, Map<String, Instant> movieRetrievedAt,
                   Map<String, String> directorNames, Map<String, Instant> directorRetrievedAt) {
        if (films.isEmpty()) {
            return;
        }
        record SourceRow(String qid, OffsetDateTime retrievedAt) {}
        List<SourceRow> sources = new ArrayList<>(directorNames.size() + films.size());
        directorNames.keySet().forEach(qid ->
                sources.add(new SourceRow(qid, OffsetDateTime.ofInstant(directorRetrievedAt.get(qid), ZoneOffset.UTC))));
        films.forEach(film ->
                sources.add(new SourceRow(film.qid(), OffsetDateTime.ofInstant(movieRetrievedAt.get(film.qid()), ZoneOffset.UTC))));
        jdbc.batchUpdate("""
                INSERT INTO wikidata_catalog_sources (qid, retrieved_at) VALUES (?, ?)
                ON CONFLICT (qid) DO UPDATE SET retrieved_at = EXCLUDED.retrieved_at
                WHERE wikidata_catalog_sources.retrieved_at <= EXCLUDED.retrieved_at
                """, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                ps.setString(1, sources.get(i).qid());
                ps.setObject(2, sources.get(i).retrievedAt());
            }

            @Override
            public int getBatchSize() {
                return sources.size();
            }
        });

        Map<String, Long> directorIds = new HashMap<>();
        if (!directorNames.isEmpty()) {
            List<Map.Entry<String, String>> dirEntries = List.copyOf(directorNames.entrySet());
            jdbc.batchUpdate("""
                    INSERT INTO directors (wikidata_qid, display_name) VALUES (?, ?)
                    ON CONFLICT (wikidata_qid) DO UPDATE SET display_name =
                        CASE WHEN 'name' = ANY(directors.editorial_fields) THEN directors.display_name ELSE EXCLUDED.display_name END
                    """, new BatchPreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps, int i) throws SQLException {
                    ps.setString(1, dirEntries.get(i).getKey());
                    ps.setString(2, dirEntries.get(i).getValue());
                }

                @Override
                public int getBatchSize() {
                    return dirEntries.size();
                }
            });
            String[] dirQids = dirEntries.stream().map(Map.Entry::getKey).toArray(String[]::new);
            jdbc.query("SELECT id, wikidata_qid FROM directors WHERE wikidata_qid = ANY(?)",
                    rs -> {
                        directorIds.put(rs.getString("wikidata_qid"), rs.getLong("id"));
                    }, (Object) dirQids);
        }

        jdbc.batchUpdate("""
                INSERT INTO movies (wikidata_qid, title, original_title, year, runtime_minutes) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (wikidata_qid) DO UPDATE SET
                    title = CASE WHEN 'title' = ANY(movies.editorial_fields) THEN movies.title ELSE EXCLUDED.title END,
                    original_title = CASE WHEN 'originalTitle' = ANY(movies.editorial_fields)
                        THEN movies.original_title ELSE EXCLUDED.original_title END,
                    year = CASE WHEN 'year' = ANY(movies.editorial_fields) THEN movies.year ELSE EXCLUDED.year END,
                    runtime_minutes = CASE WHEN 'runtimeMinutes' = ANY(movies.editorial_fields)
                        THEN movies.runtime_minutes ELSE EXCLUDED.runtime_minutes END
                """, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                WikidataFilm f = films.get(i);
                ps.setString(1, f.qid());
                ps.setString(2, f.title());
                if (f.originalTitle() == null) ps.setNull(3, Types.VARCHAR); else ps.setString(3, f.originalTitle());
                if (f.year() == null) ps.setNull(4, Types.INTEGER); else ps.setInt(4, f.year());
                if (f.runtime() == null) ps.setNull(5, Types.INTEGER); else ps.setInt(5, f.runtime());
            }

            @Override
            public int getBatchSize() {
                return films.size();
            }
        });

        Map<String, Long> movieIds = new HashMap<>();
        String[] filmQids = films.stream().map(WikidataFilm::qid).toArray(String[]::new);
        jdbc.query("SELECT id, wikidata_qid FROM movies WHERE wikidata_qid = ANY(?)",
                rs -> {
                    movieIds.put(rs.getString("wikidata_qid"), rs.getLong("id"));
                }, (Object) filmQids);

        Long[] idArray = films.stream().map(f -> movieIds.get(f.qid())).toArray(Long[]::new);
        jdbc.update("DELETE FROM movie_directors WHERE movie_id = ANY(?)", (Object) idArray);
        jdbc.update("DELETE FROM movie_title_variants WHERE movie_id = ANY(?)", (Object) idArray);
        jdbc.update("DELETE FROM movie_external_ids WHERE movie_id = ANY(?) AND provider = 'imdb'", (Object) idArray);

        record MovieDirectorRow(long movieId, long directorId) {}
        record VariantRow(long movieId, String lang, String title) {}
        record ImdbRow(long movieId, String imdbId) {}
        List<MovieDirectorRow> mdRows = new ArrayList<>();
        List<VariantRow> variantRows = new ArrayList<>();
        List<ImdbRow> imdbRows = new ArrayList<>();

        for (WikidataFilm film : films) {
            long movieId = movieIds.get(film.qid());
            for (String dirQid : film.directors()) {
                Long dirId = directorIds.get(dirQid);
                if (dirId != null) mdRows.add(new MovieDirectorRow(movieId, dirId));
            }
            for (var v : film.variants()) {
                variantRows.add(new VariantRow(movieId, v.language(), v.title()));
            }
            for (String imdbId : film.imdbIds()) {
                imdbRows.add(new ImdbRow(movieId, imdbId));
            }
        }

        if (!mdRows.isEmpty()) {
            jdbc.batchUpdate("INSERT INTO movie_directors (movie_id, director_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ps.setLong(1, mdRows.get(i).movieId());
                            ps.setLong(2, mdRows.get(i).directorId());
                        }

                        @Override
                        public int getBatchSize() {
                            return mdRows.size();
                        }
                    });
        }
        if (!variantRows.isEmpty()) {
            jdbc.batchUpdate("INSERT INTO movie_title_variants (movie_id, language_tag, title) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ps.setLong(1, variantRows.get(i).movieId());
                            ps.setString(2, variantRows.get(i).lang());
                            ps.setString(3, variantRows.get(i).title());
                        }

                        @Override
                        public int getBatchSize() {
                            return variantRows.size();
                        }
                    });
        }
        if (!imdbRows.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO movie_external_ids (movie_id, provider, external_id) VALUES (?, 'imdb', ?)
                    ON CONFLICT (provider, external_id) DO NOTHING
                    """, new BatchPreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps, int i) throws SQLException {
                    ps.setLong(1, imdbRows.get(i).movieId());
                    ps.setString(2, imdbRows.get(i).imdbId());
                }

                @Override
                public int getBatchSize() {
                    return imdbRows.size();
                }
            });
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
