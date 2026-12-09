package com.afterframe.backend.catalog;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.afterframe.backend.AfterFrameBackendApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers(disabledWithoutDocker = true)
class CatalogApiTest {
    @Container
    private static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            "postgres@sha256:e3d24f6906d0760bf4da0dae872415391ededefad23fd471c47dc53b0ddf3c42");
    private static final JsonMapper json = JsonMapper.builder().build();
    private static final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static ServletWebServerApplicationContext context;
    private static String baseUrl;

    @BeforeAll
    static void startBackendAndSeedCatalog() {
        var application = new SpringApplication(AfterFrameBackendApplication.class);
        application.setRegisterShutdownHook(false);
        context = (ServletWebServerApplicationContext) application.run(
                "--server.port=0", "--spring.profiles.active=local-db",
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword());
        baseUrl = "http://127.0.0.1:" + context.getWebServer().getPort();
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        jdbc.update("""
                INSERT INTO movies (wikidata_qid, title, original_title, year, runtime_minutes) VALUES
                    ('Q100', 'Shared Title', 'Original Name', 1998, 101),
                    ('Q200', 'Shared Title', NULL, 2024, NULL),
                    (NULL, '100% Real', NULL, NULL, NULL)
                """);
        jdbc.update("""
                INSERT INTO directors (wikidata_qid, display_name) VALUES
                    ('Q101', 'First Director'), (NULL, 'Second Director'), (NULL, 'No Collected Films')
                """);
        jdbc.update("INSERT INTO movie_directors (movie_id, director_id) VALUES (1, 1), (1, 2), (2, 2), (3, 1)");
        jdbc.update("""
                INSERT INTO movie_title_variants (movie_id, language_tag, title)
                VALUES (1, 'zh-hans', '片名'), (1, 'zh', '片名'), (1, 'en', 'Alternate Title'),
                       (1, 'es', 'Parásitos'), (1, 'es-419', 'Parásitos')
                """);
        jdbc.update("""
                INSERT INTO director_name_variants (director_id, language_tag, name)
                VALUES (2, 'zh-hans', '第二导演'), (2, 'ja', 'セカンド・ディレクター'), (2, 'es', 'Segundo Director')
                """);
        jdbc.update("""
                INSERT INTO wikidata_catalog_sources (qid, retrieved_at)
                VALUES ('Q100', '2025-01-01T00:00:00Z'), ('Q101', '2025-01-01T00:00:00Z')
                """);
    }

    @AfterAll
    static void stopBackend() {
        client.close();
        if (context != null) {
            context.close();
        }
    }

    @Test
    void reimportPreservesEditedFieldsAndUpdatesUneditedSourceFacts() {
        var jdbc = context.getBean(JdbcTemplate.class);
        var transactions = context.getBean(TransactionTemplate.class);
        var importer = new WikidataCatalogWriter(jdbc);
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            long memberId = jdbc.queryForObject("""
                    INSERT INTO users (email, password_hash, email_verified_at)
                    VALUES ('catalog-reimport@example.test', 'fixture-hash', statement_timestamp()) RETURNING id
                    """, Long.class);
            jdbc.update("INSERT INTO user_movies (user_id, movie_id, status) VALUES (?, 1, 'WATCHED')", memberId);
            jdbc.update("""
                    UPDATE movies SET title = 'Reviewed Title', runtime_minutes = NULL,
                        editorial_fields = ARRAY['title', 'runtimeMinutes'] WHERE wikidata_qid = 'Q100'
                    """);
            jdbc.update("UPDATE directors SET display_name = 'Reviewed Name', editorial_fields = ARRAY['name'] WHERE id = 1");
            Instant retrieved = Instant.parse("2025-02-01T00:00:00Z");
            long directorId = importer.saveDirector("Q101", "New source director", retrieved);
            importer.saveMovie(new WikidataFilm("Q100", "New source title", "New original", 2001, 103,
                    List.of("Q101"), List.of(), Set.of(new WikidataFilm.TitleVariant("es", "Título nuevo"))),
                    Map.of("Q101", directorId), retrieved);

            assertEquals(1, directorId);
            assertEquals("Reviewed Name", jdbc.queryForObject("SELECT display_name FROM directors WHERE id = 1", String.class));
            var updated = jdbc.queryForMap("SELECT id, title, original_title, year, runtime_minutes FROM movies WHERE wikidata_qid = 'Q100'");
            assertEquals(1L, updated.get("id"));
            assertEquals("Reviewed Title", updated.get("title"));
            assertEquals("New original", updated.get("original_title"));
            assertEquals(2001, updated.get("year"));
            assertNull(updated.get("runtime_minutes"));
            assertEquals("Título nuevo",
                    jdbc.queryForObject("SELECT title FROM movie_title_variants WHERE movie_id = 1 AND language_tag = 'es'", String.class));
            assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM movie_directors WHERE movie_id = 1 AND director_id = 1", Long.class));
            assertEquals("WATCHED", jdbc.queryForObject("SELECT status FROM user_movies WHERE user_id = ? AND movie_id = 1",
                    String.class, memberId));
        });
    }

    @Test
    void previewsAndAppliesPersistedItemsWithPartialFailuresAndProviderPause() {
        var jdbc = context.getBean(JdbcTemplate.class);
        var transactions = context.getBean(TransactionTemplate.class);
        var imports = new CatalogImports(jdbc, transactions, json, true);
        transactions.executeWithoutResult(transaction -> {
            transaction.setRollbackOnly();
            long id = imports.create(1, List.of("Q903", "Q902", "Q901", "Q901"));
            assertEquals(3, imports.details(id).items().size());
            assertEquals(2, imports.details(id).items().getFirst().occurrences());
            assertEquals("PREVIEWING", imports.details(id).job().state());
            assertThrows(ResponseStatusException.class,
                    () -> imports.queueApply(id));

            Instant retrieved = Instant.parse("2025-03-01T00:00:00Z");
            imports.advance(qid -> new WikidataPreview(
                    new WikidataFilm(qid, "Preview fixture", null, 2018, 96, List.of("Q991"), List.of("tt991"),
                            Set.of(new WikidataFilm.TitleVariant("es", "Spanish title"))), retrieved,
                    List.of(new WikidataPreview.Director("Q991", "Director fixture", retrieved))));
            imports.advance(qid -> { throw new WikidataClient.TemporarilyUnavailable(120); });
            assertEquals("PAUSED", imports.details(id).job().state());
            assertThrows(ResponseStatusException.class,
                    () -> imports.resume(id));
            assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM movies WHERE wikidata_qid = 'Q901'", Long.class));
            assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM directors WHERE wikidata_qid = 'Q991'", Long.class));

            jdbc.update("UPDATE catalog_import_jobs SET retry_at = clock_timestamp() WHERE id = ?", id);
            var resumed = new CatalogImports(jdbc, transactions, json, true);
            resumed.resume(id);
            resumed.advance(qid -> new WikidataPreview(
                    new WikidataFilm(qid, "Conflicting fixture", null, 2018, 96, List.of("Q992"), List.of("tt991"),
                            Set.of()), retrieved, List.of(new WikidataPreview.Director("Q992", "Rolled-back director", retrieved))));
            resumed.advance(qid -> { throw new WikidataClient.MissingEntity("Missing fixture"); });
            assertEquals("READY", resumed.details(id).job().state());
            assertEquals(List.of("READY", "READY", "INVALID"),
                    resumed.details(id).items().stream().map(CatalogImports.Item::state).toList());

            resumed.queueApply(id);
            resumed.advance(qid -> { throw new AssertionError("Apply should use the saved preview."); });
            assertEquals("APPLYING", resumed.details(id).job().state());
            resumed.advance(qid -> { throw new AssertionError("Apply should use the saved preview."); });
            assertEquals("FINISHED", resumed.details(id).job().state());
            assertEquals(List.of("APPLIED", "FAILED", "INVALID"),
                    resumed.details(id).items().stream().map(CatalogImports.Item::state).toList());
            assertEquals("Spanish title", jdbc.queryForObject("""
                    SELECT v.title FROM movie_title_variants v JOIN movies m ON m.id = v.movie_id
                    WHERE m.wikidata_qid = 'Q901' AND v.language_tag = 'es'
                    """, String.class));
            assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM directors WHERE wikidata_qid = 'Q992'", Long.class));
            assertThrows(ResponseStatusException.class,
                    () -> resumed.queueApply(id));
        });
    }

    @Test
    void browsesAtMostSixPublicFilmsWithStableOrdering() throws Exception {
        var smallCatalog = get("/api/movies/browse", 200);
        assertEquals(3, smallCatalog.path("items").size());
        assertEquals(2, smallCatalog.path("items").get(0).path("id").intValue());
        assertEquals(1, smallCatalog.path("items").get(1).path("id").intValue());
        assertTrue(smallCatalog.path("items").get(2).path("year").isNull());
        assertFalse(smallCatalog.path("hasMore").booleanValue());

        var jdbc = context.getBean(JdbcTemplate.class);
        jdbc.update("""
                INSERT INTO movies (title, year) VALUES
                    ('Homepage fixture A', 2024), ('Homepage fixture B', 2024),
                    ('Homepage fixture C', 2001), ('Homepage fixture D', 2000)
                """);
        try {
            var browse = get("/api/movies/browse", 200);
            var items = browse.path("items");
            assertEquals(6, items.size());
            assertEquals(2, items.get(0).path("id").intValue());
            assertEquals("Homepage fixture A", items.get(1).path("title").stringValue());
            assertEquals("Homepage fixture B", items.get(2).path("title").stringValue());
            assertEquals(1, items.get(5).path("id").intValue());
            assertTrue(browse.path("hasMore").booleanValue());
            assertEquals(7, browse.path("totalItems").longValue());
            assertEquals(2, browse.path("totalPages").longValue());
            var last = get("/api/movies/browse?page=1&size=6", 200);
            assertEquals(1, last.path("items").size());
            assertEquals(3, last.path("items").get(0).path("id").longValue());
            assertFalse(last.path("hasMore").booleanValue());
            var beyond = get("/api/movies/browse?page=2&size=6", 200);
            assertEquals(2, beyond.path("totalPages").longValue());
            assertTrue(beyond.path("items").isEmpty());
        } finally {
            jdbc.update("DELETE FROM movies WHERE title IN (?, ?, ?, ?)",
                    "Homepage fixture A", "Homepage fixture B", "Homepage fixture C", "Homepage fixture D");
        }
    }

    @Test
    void findsDistinctSameTitleFilmsAndPaginates() throws Exception {
        JsonNode firstPage = get("/api/movies?query=%20shared%20title%20&size=1", 200);
        assertTrue(firstPage.path("hasMore").booleanValue());
        assertEquals(2, firstPage.path("totalItems").longValue());
        assertEquals(2, firstPage.path("totalPages").longValue());
        JsonNode newer = firstPage.path("items").get(0);
        assertEquals(2, newer.path("id").longValue());
        assertEquals("Q200", newer.path("wikidataQid").stringValue());
        assertEquals(2024, newer.path("year").intValue());
        assertTrue(newer.path("runtimeMinutes").isNull());
        assertEquals("Second Director", newer.path("directors").get(0).path("name").stringValue());

        JsonNode secondPage = get("/api/movies?query=shared%20title&size=1&page=1", 200);
        assertFalse(secondPage.path("hasMore").booleanValue());
        assertEquals(1, secondPage.path("items").get(0).path("id").longValue());
        var byYear = get("/api/movies?query=shared&year=1998", 200);
        assertEquals(1998, byYear.path("items").get(0).path("year").intValue());
        assertEquals(1, byYear.path("totalItems").longValue());
        assertEquals(1, byYear.path("totalPages").longValue());
    }

    @Test
    void searchesTitleVariantsLiterallyWithoutDuplicateMatches() throws Exception {
        for (String query : new String[] {"%E7%89%87%E5%90%8D", "alternate", "original%20name", "PAR%C3%81SITOS"}) {
            JsonNode items = get("/api/movies?query=" + query, 200).path("items");
            assertEquals(1, items.size());
            assertEquals(1, items.get(0).path("id").longValue());
        }
        assertEquals("100% Real", get("/api/movies?query=%25", 200).path("items").get(0)
                .path("title").stringValue());
        assertTrue(get("/api/movies?query=no-matches", 200).path("items").isEmpty());

        // Director name search works across English, Chinese, Japanese, and Spanish variants.
        for (String query : new String[] {"second%20director", "%E7%AC%AC%E4%BA%8C%E5%AF%BC%E6%BC%94",
                "%E3%82%BB%E3%82%AB%E3%83%B3%E3%83%89%E3%83%BB%E3%83%87%E3%82%A3%E3%83%AC%E3%82%AF%E3%82%BF%E3%83%BC",
                "segundo%20director"}) {
            JsonNode byDirector = get("/api/movies?query=" + query, 200);
            assertEquals(2, byDirector.path("totalItems").longValue());
            assertEquals(2, byDirector.path("items").get(0).path("id").longValue());
            assertEquals(1, byDirector.path("items").get(1).path("id").longValue());
        }

        JsonNode byDirectorAndYear = get("/api/movies?query=First%20Director&year=1998", 200);
        assertEquals(1, byDirectorAndYear.path("totalItems").longValue());
        assertEquals(1, byDirectorAndYear.path("items").get(0).path("id").longValue());

        // Localized display titles match X-AfterFrame-Locale header (zh-CN, es-MX, en).
        var zhResp = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/movies/1"))
                .header("X-AfterFrame-Locale", "zh-CN").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, zhResp.statusCode());
        assertEquals("片名", json.readTree(zhResp.body()).path("movie").path("title").stringValue());

        var esResp = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/movies/1"))
                .header("X-AfterFrame-Locale", "es-MX").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, esResp.statusCode());
        assertEquals("Parásitos", json.readTree(esResp.body()).path("movie").path("title").stringValue());
    }

    @Test
    void followsDirectorLinksToCollectedFilmsAndReturnsSourceRecords() throws Exception {
        JsonNode film = get("/api/movies/1", 200);
        assertEquals("Q100", film.path("movie").path("wikidataQid").stringValue());
        assertEquals("https://www.wikidata.org/wiki/Q100", film.path("sources").get(0).path("url").stringValue());
        assertEquals(101, film.path("movie").path("runtimeMinutes").intValue());
        assertEquals(2, film.path("movie").path("directors").size());
        long directorId = film.path("movie").path("directors").get(0).path("id").longValue();
        JsonNode director = get("/api/directors/" + directorId + "/movies", 200);
        assertEquals("First Director", director.path("director").path("name").stringValue());
        assertEquals("CC0-1.0", director.path("sources").get(0).path("license").stringValue());
        JsonNode collected = director.path("collectedFilms").path("items");
        assertEquals(2, collected.size());
        assertEquals(1, collected.get(0).path("id").longValue());
        assertEquals(3, collected.get(1).path("id").longValue());
        assertTrue(collected.get(1).path("year").isNull());
        var lastPage = get("/api/directors/" + directorId + "/movies?size=1&page=1", 200).path("collectedFilms");
        assertEquals(2, lastPage.path("totalItems").intValue());
        assertEquals(2, lastPage.path("totalPages").intValue());
        assertEquals(3, lastPage.path("items").get(0).path("id").longValue());
        assertFalse(lastPage.path("hasMore").booleanValue());
        assertTrue(get("/api/directors/3/movies", 200).path("collectedFilms").path("items").isEmpty());
    }

    @Test
    void reportsInvalidRequestsAndMissingRecords() throws Exception {
        for (String path : new String[] {"/api/movies", "/api/movies?query=%20", "/api/movies?query=title&size=101",
                "/api/movies?query=title&year=0", "/api/movies?query=title&page=-1",
                "/api/movies/browse?size=0", "/api/movies/browse?page=-1", "/api/movies/no-id",
                "/api/directors/0/movies"}) {
            get(path, 400);
        }
        get("/api/movies/999", 404);
        get("/api/directors/999/movies", 404);
    }

    @Test
    void returnsImdbRatingsInBrowseAndFilmDetailsWhenAvailable() throws Exception {
        var jdbc = context.getBean(JdbcTemplate.class);
        jdbc.update("""
                INSERT INTO movie_imdb_ratings (movie_id, imdb_id, average_rating, num_votes)
                VALUES (1, 'tt0000001', 8.7, 250000)
                """);
        jdbc.update("""
                INSERT INTO movie_posters (movie_id, provider, tmdb_id, poster_path)
                VALUES (1, 'tmdb', 843, '/test-poster.jpg')
                """);
        try {
            var browse = get("/api/movies/browse", 200).path("items");
            JsonNode unrated = browse.get(0);
            JsonNode rated = browse.get(1);
            assertEquals(2, unrated.path("id").longValue());
            assertTrue(unrated.path("imdbRating").isNull());
            assertTrue(unrated.path("imdbVotes").isNull());
            assertTrue(unrated.path("posterUrl").isNull());
            assertEquals(1, rated.path("id").longValue());
            assertEquals(8.7, rated.path("imdbRating").doubleValue(), 0.001);
            assertEquals(250000, rated.path("imdbVotes").intValue());
            assertEquals("https://image.tmdb.org/t/p/w342/test-poster.jpg", rated.path("posterUrl").stringValue());

            JsonNode details = get("/api/movies/1", 200).path("movie");
            assertEquals(8.7, details.path("imdbRating").doubleValue(), 0.001);
            assertEquals(250000, details.path("imdbVotes").intValue());
            assertEquals("https://image.tmdb.org/t/p/w342/test-poster.jpg", details.path("posterUrl").stringValue());
        } finally {
            jdbc.update("DELETE FROM movie_posters WHERE movie_id = 1");
            jdbc.update("DELETE FROM movie_imdb_ratings WHERE movie_id = 1");
        }
    }

    private JsonNode get(String path, int status) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(10)).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), () -> path + " returned " + response.body());
        if (status >= 400) {
            assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/problem+json"));
        }
        return json.readTree(response.body());
    }
}
