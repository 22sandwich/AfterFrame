package com.afterframe.backend.catalog;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("imdb-ratings-import")
final class ImdbRatingsImport implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ImdbRatingsImport.class);
    private static final String EXPECTED_HEADER = "tconst\taverageRating\tnumVotes";
    private static final Pattern IMDB_ID = Pattern.compile("^tt[0-9]+$");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Environment environment;

    ImdbRatingsImport(JdbcTemplate jdbc, TransactionTemplate transactions, Environment environment) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments arguments) throws Exception {
        if (!environment.matchesProfiles("local-db")) {
            throw new IllegalArgumentException("Enable local-db with the imdb-ratings-import profile.");
        }
        List<String> files = arguments.getOptionValues("imdb-ratings-file");
        if (files == null || files.size() != 1 || files.getFirst().isBlank()) {
            throw new IllegalArgumentException("Pass --imdb-ratings-file=PATH once.");
        }
        Summary summary = importFile(Path.of(files.getFirst()));
        log.info("Imported IMDb ratings for {} of {} catalog films with IMDb IDs (scanned {} rows).",
                summary.matchedFilms(), summary.catalogImdbIds(), summary.scannedRows());
    }

    Summary importFile(Path file) throws IOException {
        Map<String, Long> imdbToMovie = new HashMap<>();
        jdbc.query("SELECT external_id, movie_id FROM movie_external_ids WHERE provider = 'imdb'", row -> {
            imdbToMovie.put(row.getString("external_id"), row.getLong("movie_id"));
        });
        if (imdbToMovie.isEmpty()) {
            return new Summary(0, 0, 0);
        }

        Map<Long, RatingRow> matched = new HashMap<>();
        long scanned = 0;
        try (BufferedReader reader = openReader(file)) {
            String header = reader.readLine();
            if (!EXPECTED_HEADER.equals(header)) {
                throw new IllegalArgumentException("Expected IMDb ratings TSV header: " + EXPECTED_HEADER);
            }
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    continue;
                }
                scanned++;
                String[] parts = line.split("\t", -1);
                if (parts.length != 3) {
                    throw new IllegalArgumentException("Malformed IMDb ratings row at line " + (scanned + 1) + ".");
                }
                String imdbId = parts[0];
                Long movieId = imdbToMovie.get(imdbId);
                if (movieId == null || !IMDB_ID.matcher(imdbId).matches()
                        || "\\N".equals(parts[1]) || "\\N".equals(parts[2])) {
                    continue;
                }
                BigDecimal rating = parseRating(parts[1], scanned + 1);
                int votes = parseVotes(parts[2], scanned + 1);
                RatingRow candidate = new RatingRow(movieId, imdbId, rating, votes);
                matched.merge(movieId, candidate, (existing, incoming) ->
                        incoming.numVotes() > existing.numVotes() ? incoming : existing);
            }
        }

        List<RatingRow> rows = List.copyOf(matched.values());
        transactions.executeWithoutResult(status -> jdbc.batchUpdate("""
                INSERT INTO movie_imdb_ratings (movie_id, imdb_id, average_rating, num_votes, imported_at)
                VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)
                ON CONFLICT (movie_id) DO UPDATE SET
                    imdb_id = EXCLUDED.imdb_id,
                    average_rating = EXCLUDED.average_rating,
                    num_votes = EXCLUDED.num_votes,
                    imported_at = EXCLUDED.imported_at
                """, rows, 500, (ps, row) -> {
            ps.setLong(1, row.movieId());
            ps.setString(2, row.imdbId());
            ps.setBigDecimal(3, row.averageRating());
            ps.setInt(4, row.numVotes());
        }));
        return new Summary(matched.size(), imdbToMovie.size(), scanned);
    }

    private static BufferedReader openReader(Path file) throws IOException {
        InputStream raw = new BufferedInputStream(Files.newInputStream(file));
        raw.mark(2);
        int b1 = raw.read();
        int b2 = raw.read();
        raw.reset();
        InputStream stream = (b1 == 0x1f && b2 == 0x8b) ? new GZIPInputStream(raw) : raw;
        return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    }

    private static BigDecimal parseRating(String raw, long lineNumber) {
        try {
            BigDecimal rating = new BigDecimal(raw);
            if (rating.compareTo(BigDecimal.ZERO) < 0 || rating.compareTo(BigDecimal.TEN) > 0) {
                throw new IllegalArgumentException("Out-of-range IMDb rating at line " + lineNumber + ".");
            }
            return rating;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Invalid IMDb rating at line " + lineNumber + ".", exception);
        }
    }

    private static int parseVotes(String raw, long lineNumber) {
        try {
            int votes = Integer.parseInt(raw);
            if (votes < 0) {
                throw new IllegalArgumentException("Negative IMDb vote count at line " + lineNumber + ".");
            }
            return votes;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Invalid IMDb vote count at line " + lineNumber + ".", exception);
        }
    }

    private record RatingRow(long movieId, String imdbId, BigDecimal averageRating, int numVotes) {}
    record Summary(int matchedFilms, int catalogImdbIds, long scannedRows) {}
}
