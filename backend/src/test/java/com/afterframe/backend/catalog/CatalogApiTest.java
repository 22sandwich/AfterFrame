package com.afterframe.backend.catalog;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.afterframe.backend.AfterFrameBackendApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
                VALUES (1, 'zh-hans', '片名'), (1, 'zh', '片名'), (1, 'en', 'Alternate Title')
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
    void findsDistinctSameTitleFilmsAndPaginates() throws Exception {
        JsonNode firstPage = get("/api/movies?query=%20shared%20title%20&size=1", 200);
        assertTrue(firstPage.path("hasMore").booleanValue());
        JsonNode newer = firstPage.path("items").get(0);
        assertEquals(2, newer.path("id").longValue());
        assertEquals(2024, newer.path("year").intValue());
        assertTrue(newer.path("runtimeMinutes").isNull());
        assertEquals("Second Director", newer.path("directors").get(0).path("name").stringValue());

        JsonNode secondPage = get("/api/movies?query=shared%20title&size=1&page=1", 200);
        assertFalse(secondPage.path("hasMore").booleanValue());
        assertEquals(1, secondPage.path("items").get(0).path("id").longValue());
        assertEquals(1998, get("/api/movies?query=shared&year=1998", 200)
                .path("items").get(0).path("year").intValue());
    }

    @Test
    void searchesTitleVariantsLiterallyWithoutDuplicateMatches() throws Exception {
        for (String query : new String[] {"%E7%89%87%E5%90%8D", "alternate", "original%20name"}) {
            JsonNode items = get("/api/movies?query=" + query, 200).path("items");
            assertEquals(1, items.size());
            assertEquals(1, items.get(0).path("id").longValue());
        }
        assertEquals("100% Real", get("/api/movies?query=%25", 200).path("items").get(0)
                .path("title").stringValue());
        assertTrue(get("/api/movies?query=no-matches", 200).path("items").isEmpty());
    }

    @Test
    void followsDirectorLinksToCollectedFilmsAndReturnsSourceRecords() throws Exception {
        JsonNode film = get("/api/movies/1", 200);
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
        assertTrue(get("/api/directors/3/movies", 200).path("collectedFilms").path("items").isEmpty());
    }

    @Test
    void reportsInvalidRequestsAndMissingRecords() throws Exception {
        for (String path : new String[] {"/api/movies", "/api/movies?query=%20", "/api/movies?query=title&size=101",
                "/api/movies?query=title&year=0", "/api/movies?query=title&page=-1", "/api/movies/no-id",
                "/api/directors/0/movies"}) {
            get(path, 400);
        }
        get("/api/movies/999", 404);
        get("/api/directors/999/movies", 404);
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
