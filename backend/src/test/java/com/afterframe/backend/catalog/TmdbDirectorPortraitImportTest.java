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
class TmdbDirectorPortraitImportTest {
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
                INSERT INTO directors (id, wikidata_qid, display_name) OVERRIDING SYSTEM VALUE VALUES
                    (1, 'Q55407', 'Wong Kar-wai'),
                    (2, 'Q707131', 'Edward Yang'),
                    (3, 'Q999999', 'Fallback Director'),
                    (4, 'Q888888', 'No Portrait Director')
                """);
    }

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    @Test
    void importsDirectorPortraitsViaWikidataAndTmdbFallbackAndSkipsExisting() throws Exception {
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sparql", exchange -> {
            try (exchange) {
                String body = """
                        {"results":{"bindings":[
                          {"item":{"value":"http://www.wikidata.org/entity/Q55407"},"tmdb":{"value":"12453"}},
                          {"item":{"value":"http://www.wikidata.org/entity/Q707131"},"imdb":{"value":"nm0945981"}}
                        ]}}
                        """;
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.createContext("/3/person/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                String body = """
                        {"id":12453,"profile_path":"/wongPortrait.jpg"}
                        """;
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.createContext("/3/find/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                String body = """
                        {"person_results":[{"id":57342,"profile_path":"/edwardYang.jpg"}]}
                        """;
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.createContext("/3/search/person", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                String query = exchange.getRequestURI().getQuery();
                String body = query != null && query.contains("Fallback")
                        ? """
                          {"results":[
                            {"id":1,"name":"Fallback Director","known_for_department":"Acting","profile_path":"/wrongActor.jpg"},
                            {"id":777,"name":"Fallback Director","known_for_department":"Directing","profile_path":"/fallbackDir.jpg"}
                          ]}
                          """
                        : """
                          {"results":[{"id":888,"name":"No Portrait Director","known_for_department":"Directing","profile_path":null}]}
                          """;
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            var importer = new TmdbDirectorPortraitImport(jdbc, new StandardEnvironment());
            var auth = new TmdbDirectorPortraitImport.Auth("test-token", true);

            var first = importer.importPortraits(auth, baseUrl, baseUrl + "/sparql", false, false, 10, 2);
            assertEquals(3, first.matched());
            assertEquals(1, first.noPortrait());
            assertEquals(0, first.failed());
            assertEquals(4, first.checked());
            assertEquals("/wongPortrait.jpg",
                    jdbc.queryForObject("SELECT profile_path FROM director_portraits WHERE director_id = 1", String.class));
            assertEquals("/edwardYang.jpg",
                    jdbc.queryForObject("SELECT profile_path FROM director_portraits WHERE director_id = 2", String.class));
            assertEquals("/fallbackDir.jpg",
                    jdbc.queryForObject("SELECT profile_path FROM director_portraits WHERE director_id = 3", String.class));

            calls.set(0);
            var second = importer.importPortraits(auth, baseUrl, baseUrl + "/sparql", true, true, 10, 2);
            assertEquals(1, second.checked());
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }
}
