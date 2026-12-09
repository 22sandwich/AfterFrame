package com.afterframe.backend.catalog;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class WikidataClient implements AutoCloseable {
    private static final String ENDPOINT = "https://www.wikidata.org/w/api.php";
    private static final int BATCH_SIZE = 50;
    private static final int ATTEMPTS = 3;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper json = JsonMapper.builder().build();
    private final String userAgent;
    private final String endpoint;
    private final Duration requestInterval;
    private long lastRequestNanos;

    WikidataClient(String userAgent) {
        this(userAgent, ENDPOINT, Duration.ofSeconds(1));
    }

    WikidataClient(String userAgent, String endpoint, Duration requestInterval) {
        if (userAgent.isBlank()) {
            throw new IllegalArgumentException("Set AFTERFRAME_WIKIDATA_USER_AGENT to a client name and contact URL or email.");
        }
        this.userAgent = userAgent;
        this.endpoint = endpoint;
        this.requestInterval = requestInterval;
        this.lastRequestNanos = System.nanoTime() - requestInterval.toNanos();
    }

    Map<String, Entity> fetch(List<String> qids) throws IOException, InterruptedException {
        return fetch(qids, "labels%7Caliases%7Cclaims", false);
    }

    Map<String, Entity> fetchLenient(List<String> qids) throws IOException, InterruptedException {
        return fetch(qids, "labels%7Caliases%7Cclaims", true);
    }

    Map<String, Entity> fetchClaims(List<String> qids) throws IOException, InterruptedException {
        return fetch(qids, "claims", true);
    }

    Map<String, Entity> fetchDirectorLabels(List<String> qids) throws IOException, InterruptedException {
        return fetch(qids, "labels", false);
    }

    Map<String, Entity> fetchDirectorLabelsLenient(List<String> qids) throws IOException, InterruptedException {
        return fetch(qids, "labels", true);
    }

    Map<String, Entity> fetchLabels(List<String> qids) throws IOException, InterruptedException {
        return fetch(qids, "labels", true);
    }

    private Map<String, Entity> fetch(List<String> qids, String properties, boolean lenient) throws IOException, InterruptedException {
        Map<String, Entity> entities = new LinkedHashMap<>();
        for (int start = 0; start < qids.size(); start += BATCH_SIZE) {
            List<String> batch = qids.subList(start, Math.min(start + BATCH_SIZE, qids.size()));
            JsonNode result = request(batch, properties);
            Instant retrievedAt = Instant.now();
            for (String qid : batch) {
                JsonNode entity = result.path(qid);
                if (!qid.equals(entity.path("id").stringValue("")) || entity.has("missing")) {
                    if (lenient) {
                        continue;
                    }
                    throw new MissingEntity("Wikidata item " + qid + " is missing or redirected. Verify the canonical QID.");
                }
                entities.put(qid, new Entity(entity, retrievedAt));
            }
        }
        return entities;
    }

    private JsonNode request(List<String> batch, String properties) throws IOException, InterruptedException {
        String ids = String.join("%7C", batch);
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint
                        + "?action=wbgetentities&format=json&maxlag=5&props=" + properties + "&ids=" + ids))
                .header("User-Agent", userAgent)
                .header("Accept-Encoding", "gzip")
                .timeout(Duration.ofSeconds(15))
                .build();

        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            Duration elapsed = Duration.ofNanos(System.nanoTime() - lastRequestNanos);
            Duration wait = requestInterval.minus(elapsed);
            if (!wait.isNegative() && !wait.isZero()) {
                Thread.sleep(wait);
            }
            lastRequestNanos = System.nanoTime();
            HttpResponse<byte[]> response;
            try {
                response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            } catch (IOException exception) {
                if (attempt == ATTEMPTS) {
                    throw exception;
                }
                Thread.sleep(Duration.ofSeconds(1L << (attempt - 1)));
                continue;
            }
            int status = response.statusCode();
            int minimumDelay = 1;
            if (status == 200) {
                JsonNode result = parseResponse(response);
                String error = result.path("error").path("code").stringValue("");
                if (result.path("entities").isObject() && error.isEmpty()) {
                    return result.path("entities");
                }
                if (!"maxlag".equals(error)) {
                    throw new IOException("Wikidata did not return the requested entities.");
                }
                minimumDelay = 5;
            } else if (status != 429 && status != 502 && status != 503 && status != 504) {
                throw new IOException("Wikidata returned HTTP " + status + ".");
            }
            long delay = Math.max(Math.max(minimumDelay, 1L << (attempt - 1)), retryAfter(response));
            if (delay > 30 || attempt == ATTEMPTS) {
                throw new TemporarilyUnavailable(Math.max(60, delay));
            }
            Thread.sleep(Duration.ofSeconds(delay));
        }
        throw new TemporarilyUnavailable(60);
    }

    private JsonNode parseResponse(HttpResponse<byte[]> response) throws IOException {
        if ("gzip".equalsIgnoreCase(response.headers().firstValue("Content-Encoding").orElse(""))) {
            try (var data = new GZIPInputStream(new ByteArrayInputStream(response.body()))) {
                return json.readTree(data);
            }
        }
        return json.readTree(response.body());
    }

    private long retryAfter(HttpResponse<?> response) {
        String value = response.headers().firstValue("Retry-After").orElse("0");
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException exception) {
            try {
                Instant retryAt = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                return Duration.between(Instant.now(), retryAt).plusSeconds(1).toSeconds();
            } catch (DateTimeParseException invalidHeader) {
                return 0;
            }
        }
    }

    @Override
    public void close() {
        http.close();
    }

    static final class MissingEntity extends IOException {
        MissingEntity(String message) {
            super(message);
        }
    }

    static final class TemporarilyUnavailable extends IOException {
        final long retryAfterSeconds;

        TemporarilyUnavailable(long retryAfterSeconds) {
            super("Wikidata is temporarily unavailable. Retry the import later.");
            this.retryAfterSeconds = retryAfterSeconds;
        }
    }

    record Entity(JsonNode data, Instant retrievedAt) {}
}
