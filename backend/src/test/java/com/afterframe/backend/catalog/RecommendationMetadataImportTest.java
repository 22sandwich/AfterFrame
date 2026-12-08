package com.afterframe.backend.catalog;

import java.io.OutputStreamWriter;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import com.afterframe.backend.AfterFrameBackendApplication;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
class RecommendationMetadataImportTest {
    @Container
    private static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            "postgres@sha256:e3d24f6906d0760bf4da0dae872415391ededefad23fd471c47dc53b0ddf3c42");

    private static ConfigurableApplicationContext context;
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transactions;

    @BeforeAll
    static void start() {
        var app = new SpringApplication(AfterFrameBackendApplication.class);
        app.setRegisterShutdownHook(false);
        context = app.run(
                "--spring.main.web-application-type=none",
                "--spring.profiles.active=local-db",
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword());
        jdbc = context.getBean(JdbcTemplate.class);
        transactions = context.getBean(TransactionTemplate.class);
    }

    @AfterAll
    static void stop() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void importsGzippedAndPlainImdbRatingsIdempotentlyAndValidatesInput(@TempDir Path tempDir) throws Exception {
        long film1 = jdbc.queryForObject(
                "INSERT INTO movies (wikidata_qid, title, year) VALUES ('Q25188', 'Inception', 2010) RETURNING id",
                Long.class);
        long film2 = jdbc.queryForObject(
                "INSERT INTO movies (wikidata_qid, title, year) VALUES ('Q13417189', 'Interstellar', 2014) RETURNING id",
                Long.class);
        jdbc.update("INSERT INTO movie_external_ids (movie_id, provider, external_id) VALUES (?, 'imdb', 'tt1375666'), (?, 'imdb', 'tt0816692')",
                film1, film2);

        Path gz = tempDir.resolve("title.ratings.tsv.gz");
        try (var out = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(gz)), StandardCharsets.UTF_8)) {
            out.write("tconst\taverageRating\tnumVotes\n");
            out.write("tt1375666\t8.8\t2600000\n");
            out.write("tt9999999\t7.5\t100\n");
            out.write("tt0816692\t\\N\t\\N\n");
        }

        var importer = new ImdbRatingsImport(jdbc, transactions, context.getEnvironment());
        var first = importer.importFile(gz);
        assertEquals(1, first.matchedFilms());
        assertEquals(2, first.catalogImdbIds());
        assertEquals(3L, first.scannedRows());

        Map<String, Object> stored = jdbc.queryForMap(
                "SELECT imdb_id, average_rating, num_votes FROM movie_imdb_ratings WHERE movie_id = ?", film1);
        assertEquals("tt1375666", stored.get("imdb_id"));
        assertEquals(new BigDecimal("8.8"), stored.get("average_rating"));
        assertEquals(2600000, ((Number) stored.get("num_votes")).intValue());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM movie_imdb_ratings WHERE movie_id = ?", Integer.class, film2));

        // Plain TSV re-import updates existing row and inserts second film.
        Path plain = tempDir.resolve("title.ratings.tsv");
        Files.writeString(plain, "tconst\taverageRating\tnumVotes\ntt1375666\t8.9\t2650000\ntt0816692\t8.7\t2100000\n");
        var second = importer.importFile(plain);
        assertEquals(2, second.matchedFilms());
        assertEquals(new BigDecimal("8.9"), jdbc.queryForObject(
                "SELECT average_rating FROM movie_imdb_ratings WHERE movie_id = ?", BigDecimal.class, film1));
        assertEquals(2100000, jdbc.queryForObject(
                "SELECT num_votes FROM movie_imdb_ratings WHERE movie_id = ?", Integer.class, film2));

        Path badHeader = tempDir.resolve("bad-header.tsv");
        Files.writeString(badHeader, "wrong\theader\n");
        assertThrows(IllegalArgumentException.class, () -> importer.importFile(badHeader));

        Path badRating = tempDir.resolve("bad-rating.tsv");
        Files.writeString(badRating, "tconst\taverageRating\tnumVotes\ntt1375666\t11.5\t100\n");
        assertThrows(IllegalArgumentException.class, () -> importer.importFile(badRating));

        jdbc.update("DELETE FROM movies WHERE id IN (?, ?)", film1, film2);
    }

    @Test
    void enrichesWikidataFeaturesWithCastCapAndIdempotentRefresh() throws Exception {
        long filmId = jdbc.queryForObject(
                "INSERT INTO movies (wikidata_qid, title, year) VALUES ('Q189540', 'Seven Samurai', 1954) RETURNING id",
                Long.class);

        HttpServer wikidata = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        wikidata.createContext("/w/api.php", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            String payload;
            if (query.contains("props=claims")) {
                payload = """
                        {
                          "entities": {
                            "Q189540": {
                              "id": "Q189540",
                              "claims": {
                                "P136": [
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q130232"}}}},
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q188473"}}}}
                                ],
                                "P495": [
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q17"}}}}
                                ],
                                "P364": [
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q5287"}}}}
                                ],
                                "P58": [
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q8006"}}}}
                                ],
                                "P161": [
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q37001"}}}},
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q37002"}}}},
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q37003"}}}},
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q37004"}}}},
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q37005"}}}},
                                  {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q37006"}}}}
                                ]
                              }
                            }
                          }
                        }
                        """;
            } else {
                payload = """
                        {
                          "entities": {
                            "Q130232": {"id":"Q130232","labels":{"en":{"value":"drama film"}}},
                            "Q188473": {"id":"Q188473","labels":{"en":{"value":"action film"}}},
                            "Q17": {"id":"Q17","labels":{"en":{"value":"Japan"}}},
                            "Q5287": {"id":"Q5287","labels":{"en":{"value":"Japanese"}}},
                            "Q8006": {"id":"Q8006","labels":{"mul":{"value":"Akira Kurosawa"}}},
                            "Q37001": {"id":"Q37001","labels":{"en":{"value":"Toshiro Mifune"}}},
                            "Q37002": {"id":"Q37002","labels":{"en":{"value":"Takashi Shimura"}}},
                            "Q37003": {"id":"Q37003","labels":{"en":{"value":"Keiko Tsushima"}}},
                            "Q37004": {"id":"Q37004","labels":{"en":{"value":"Isao Kimura"}}},
                            "Q37005": {"id":"Q37005","labels":{"en":{"value":"Daisuke Kato"}}}
                          }
                        }
                        """;
            }
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        wikidata.start();
        try (var client = new WikidataClient("AfterFrameTest/0.1 (test@example.test)",
                "http://127.0.0.1:" + wikidata.getAddress().getPort() + "/w/api.php", Duration.ZERO)) {
            var enricher = new WikidataFeatureEnrichment(jdbc, transactions, context.getEnvironment(), "AfterFrameTest/0.1");
            var first = enricher.enrich(client, true, 50);
            assertEquals(1, first.filmsProcessed());
            assertEquals(10, first.featuresStored());

            List<String> castQids = jdbc.queryForList(
                    "SELECT wikidata_qid FROM movie_features WHERE movie_id = ? AND feature_type = 'CAST' ORDER BY wikidata_qid",
                    String.class, filmId);
            assertEquals(List.of("Q37001", "Q37002", "Q37003", "Q37004", "Q37005"), castQids);
            assertEquals("Akira Kurosawa", jdbc.queryForObject(
                    "SELECT label FROM movie_features WHERE movie_id = ? AND feature_type = 'WRITER'",
                    String.class, filmId));

            // Resumable mode skips already-enriched film.
            var skipped = enricher.enrich(client, true, 50);
            assertEquals(0, skipped.filmsProcessed());

            // Refresh mode re-imports cleanly without duplicates.
            var refreshed = enricher.enrich(client, false, 50);
            assertEquals(1, refreshed.filmsProcessed());
            assertEquals(10, jdbc.queryForObject(
                    "SELECT count(*) FROM movie_features WHERE movie_id = ?", Integer.class, filmId));
            assertTrue(jdbc.queryForObject(
                    "SELECT count(*) FROM flyway_schema_history WHERE version = '18' AND success", Integer.class) == 1);
        } finally {
            wikidata.stop(0);
            jdbc.update("DELETE FROM movies WHERE id = ?", filmId);
        }
    }
}
