package com.afterframe.backend.identity;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.afterframe.backend.AfterFrameBackendApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
class MemberSessionTest {
    @Container
    private static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            "postgres@sha256:e3d24f6906d0760bf4da0dae872415391ededefad23fd471c47dc53b0ddf3c42");
    private static final String PASSWORD = "local fixture password";
    private static final JsonMapper json = JsonMapper.builder().build();
    private static ServletWebServerApplicationContext context;
    private static String origin;

    @BeforeAll
    static void start() {
        var application = new SpringApplication(AfterFrameBackendApplication.class);
        application.setRegisterShutdownHook(false);
        context = (ServletWebServerApplicationContext) application.run("--server.port=0",
                "--spring.profiles.active=local-db", "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword());
        origin = "http://127.0.0.1:" + context.getWebServer().getPort();
        var jdbc = context.getBean(JdbcTemplate.class);
        String hash = context.getBean(PasswordEncoder.class).encode(PASSWORD);
        jdbc.update("""
                INSERT INTO users (email, password_hash, email_verified_at, status) VALUES
                    ('active@example.test', ?, CURRENT_TIMESTAMP, 'ACTIVE'),
                    ('disabled@example.test', ?, CURRENT_TIMESTAMP, 'DISABLED')
                """, hash, hash);
        jdbc.update("INSERT INTO movies (title, year) VALUES ('Public film', 2010)");
    }

    @AfterAll
    static void stop() {
        if (context != null) context.close();
    }

    @Test
    void protectsMemberSessionAndKeepsCatalogPublic() throws Exception {
        try (var guest = new Browser()) {
            assertEquals(401, guest.get("/api/auth/session").statusCode());
            var catalog = guest.get("/api/movies?query=public");
            assertEquals(200, catalog.statusCode());
            assertEquals("Public film", json.readTree(catalog.body()).path("items").get(0).path("title").stringValue());
            assertEquals(200, guest.get("/actuator/health").statusCode());
            assertTrue(catalog.headers().allValues("Set-Cookie").isEmpty());
        }
    }

    @Test
    void loginRotatesTheSessionAndCsrfThenLogoutInvalidatesTheSession() throws Exception {
        try (var browser = new Browser(); var other = new Browser()) {
            assertEquals(403, browser.login("active@example.test", PASSWORD, null).statusCode());
            JsonNode beforeCsrf = browser.csrf();
            String beforeCookie = browser.sessionId();
            var login = browser.login("ACTIVE@example.test", PASSWORD, beforeCsrf);
            assertEquals(200, login.statusCode(), login::body);
            assertEquals("active@example.test", json.readTree(login.body()).path("email").stringValue());
            assertFalse(login.body().contains(PASSWORD));
            String afterCookie = browser.sessionId();
            assertNotEquals(beforeCookie, afterCookie);
            var cookieHeader = login.headers().firstValue("Set-Cookie").orElseThrow();
            assertTrue(cookieHeader.contains("HttpOnly"));
            assertTrue(cookieHeader.contains("SameSite=Lax"));
            assertEquals(401, other.getWithCookie("/api/auth/session", beforeCookie).statusCode());
            assertEquals(401, other.get("/api/auth/session").statusCode());
            assertEquals(200, browser.get("/api/auth/session").statusCode());
            assertEquals(403, browser.post("/api/auth/logout", Map.of(), beforeCsrf).statusCode());
            assertEquals(200, browser.get("/api/auth/session").statusCode());
            assertEquals(204, browser.post("/api/auth/logout", Map.of(), browser.csrf()).statusCode());
            assertEquals(401, browser.get("/api/auth/session").statusCode());
            assertEquals(401, other.getWithCookie("/api/auth/session", afterCookie).statusCode());
        }
    }

    @Test
    void invalidCredentialsAndDisabledAccountsReturnTheSameError() throws Exception {
        try (var browser = new Browser()) {
            var wrong = browser.login("active@example.test", "wrong password", browser.csrf());
            var disabled = browser.login("disabled@example.test", PASSWORD, browser.csrf());
            var unknown = browser.login("unknown@example.test", PASSWORD, browser.csrf());
            for (var failure : List.of(wrong, disabled, unknown)) {
                assertEquals(401, failure.statusCode());
                assertEquals("The email or password is incorrect.",
                        json.readTree(failure.body()).path("detail").stringValue());
            }
            assertEquals(401, browser.get("/api/auth/session").statusCode());
        }
    }

    private static final class Browser implements AutoCloseable {
        private final CookieManager cookies = new CookieManager();
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        JsonNode csrf() throws Exception {
            var response = get("/api/auth/csrf");
            assertEquals(200, response.statusCode(), response::body);
            return json.readTree(response.body());
        }

        String sessionId() {
            return cookies.getCookieStore().getCookies().stream().filter(cookie -> cookie.getName().equals("AFSESSION"))
                    .map(HttpCookie::getValue).findFirst().orElseThrow();
        }

        HttpResponse<String> login(String email, String password, JsonNode csrf) throws Exception {
            return post("/api/auth/login", Map.of("email", email, "password", password), csrf);
        }

        HttpResponse<String> post(String path, Map<String, String> data, JsonNode csrf) throws Exception {
            var request = request(path).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data)));
            if (csrf != null) request.header(csrf.path("headerName").stringValue(), csrf.path("token").stringValue());
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> get(String path) throws Exception {
            return client.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> getWithCookie(String path, String sessionId) throws Exception {
            return client.send(request(path).header("Cookie", "AFSESSION=" + sessionId).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        private HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create(origin + path)).timeout(Duration.ofSeconds(10));
        }

        @Override
        public void close() {
            client.close();
        }
    }
}
