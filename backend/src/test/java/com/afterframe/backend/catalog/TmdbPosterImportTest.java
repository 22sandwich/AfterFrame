package com.afterframe.backend.catalog;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Testcontainers(disabledWithoutDocker = true)
class TmdbPosterImportTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            "postgres@sha256:e3d24f6906d0760bf4da0dae872415391ededefad23fd471c47dc53b0ddf3c42");
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void startDatabase() {
        POSTGRES.start();
        var dataSource = new PGSimpleDataSource();
        dataSource.setURL(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).load().migrate();
        jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT INTO movies (id, title, year) OVERRIDING SYSTEM VALUE VALUES
                    (1, 'In the Mood for Love', 2000),
                    (2, 'No Poster Film', 1995),
                    (3, 'Bad Path Film', 1999)
                """);
        jdbc.update("""
                INSERT INTO movie_external_ids (movie_id, provider, external_id) VALUES
                    (1, 'imdb', 'tt0118694'),
                    (2, 'imdb', 'tt0000002'),
                    (3, 'imdb', 'tt0000003')
                """);
    }

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    @Test
    void importsValidTmdbPosterPathsAndSkipsExistingWhenOnlyMissing() throws Exception {
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/3/find/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                String path = exchange.getRequestURI().getPath();
                String authHeader = exchange.getRequestHeaders().getFirst("Authorization");
                assertEquals("Bearer test-token", authHeader);
                String body = switch (path) {
                    case "/3/find/tt0118694" -> """
                            {"movie_results":[{"id":843,"poster_path":"/iYypPT4bhqXfq1b6EnmxvRt6b2Y.jpg"}]}
                            """;
                    case "/3/find/tt0000002" -> """
                            {"movie_results":[{"id":999,"poster_path":null}]}
                            """;
                    default -> """
                            {"movie_results":[{"id":888,"poster_path":"https://evil.test/x.jpg"}]}
                            """;
                };
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            var importer = new TmdbPosterImport(jdbc, new StandardEnvironment());
            var auth = new TmdbPosterImport.Auth("test-token", true);

            var first = importer.importPosters(auth, baseUrl, false, 10, 2);
            assertEquals(1, first.matched());
            assertEquals(2, first.noPoster());
            assertEquals(0, first.failed());
            assertEquals(3, first.checked());
            assertEquals("/iYypPT4bhqXfq1b6EnmxvRt6b2Y.jpg",
                    jdbc.queryForObject("SELECT poster_path FROM movie_posters WHERE movie_id = 1", String.class));
            assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM movie_posters", Long.class));

            calls.set(0);
            var second = importer.importPosters(auth, baseUrl, true, 10, 2);
            assertEquals(2, second.checked());
            assertEquals(2, calls.get());
        } finally {
            server.stop(0);
        }
    }
}
