package com.afterframe.backend.identity;

import java.io.IOException;
import java.net.CookieManager;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.afterframe.backend.AfterFrameBackendApplication;
import com.sun.net.httpserver.HttpServer;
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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
class EmailRegistrationTest {
    @Container
    private static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            "postgres@sha256:e3d24f6906d0760bf4da0dae872415391ededefad23fd471c47dc53b0ddf3c42");
    private static final String PASSWORD = "new-pass";
    private static final String FROM = "afterframe@example.test";
    private static final String REJECTED_RECIPIENT = "rejected-delivery@example.test";
    private static final String PROVIDER_ERROR = "Fixture provider detail";
    private static final JsonMapper json = JsonMapper.builder().build();
    private static final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private static final Map<String, JsonNode> messages = new ConcurrentHashMap<>();
    private static HttpServer provider;
    private static ServletWebServerApplicationContext context;
    private static JdbcTemplate jdbc;
    private static String authUrl;
    private static InvitationService invitations;
    private static long adminId;

    @BeforeAll
    static void startApplication() throws IOException {
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/emails", exchange -> {
            try (exchange) {
                if (!"POST".equals(exchange.getRequestMethod())
                        || !"Bearer fixture-key".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                        || !"application/json".equals(exchange.getRequestHeaders().getFirst("Content-Type"))) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                var message = json.readTree(exchange.getRequestBody());
                String recipient = message.path("to").path(0).stringValue();
                messages.put(recipient, message);
                boolean reject = REJECTED_RECIPIENT.equals(recipient);
                byte[] response = (reject ? "{\"message\":\"" + PROVIDER_ERROR + "\"}" : "{\"id\":\"fixture\"}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(reject ? 429 : 200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        provider.start();
        var application = new SpringApplication(AfterFrameBackendApplication.class);
        application.setRegisterShutdownHook(false);
        context = (ServletWebServerApplicationContext) application.run("--server.port=0",
                "--spring.profiles.active=local-db", "--afterframe.registration.enabled=true",
                "--afterframe.registration.from=" + FROM,
                "--afterframe.password-reset.enabled=true",
                "--afterframe.password-reset.frontend-origin=https://trial.example.test",
                "--afterframe.mail.resend.enabled=true", "--AFTERFRAME_RESEND_API_KEY=fixture-key",
                "--afterframe.mail.resend.endpoint=http://127.0.0.1:" + provider.getAddress().getPort() + "/emails",
                "--spring.datasource.url=" + postgres.getJdbcUrl(), "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--afterframe.auth.rate-limit.enabled=false");
        authUrl = "http://127.0.0.1:" + context.getWebServer().getPort() + "/api/auth";
        jdbc = context.getBean(JdbcTemplate.class);
        invitations = context.getBean(InvitationService.class);
        adminId = jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, email_verified_at, role)
                VALUES ('admin@example.test', 'fixture-hash', CURRENT_TIMESTAMP, 'ADMIN') RETURNING id
                """, Long.class);
    }

    @AfterAll
    static void stopApplication() {
        http.close();
        if (context != null) context.close();
        if (provider != null) provider.stop(0);
    }

    @Test
    void createsAccountOnlyAfterProvingEmailAndConsumesBothSecrets() throws Exception {
        var invitation = issue();
        String address = "new-member@example.test";
        assertEquals(202, request(invitation.code(), address));
        assertFalse(exists(address));
        String token = tokenSentTo(address);
        assertArrayEquals(IdentityToken.digest(token), jdbc.queryForObject(
                "SELECT token_hash FROM registration_verifications WHERE invitation_id = ?", byte[].class, invitation.id()));
        assertEquals(400, register(token, "short-7"));
        assertFalse(exists(address));
        assertEquals(201, register(token, PASSWORD));
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, address);
        assertTrue(context.getBean(PasswordEncoder.class).matches(PASSWORD, hash));
        assertTrue(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM invitations i JOIN users u ON u.id = i.used_by
                         WHERE i.id = ? AND u.email = ? AND u.email_verified_at IS NOT NULL)
                """, Boolean.class, invitation.id(), address));
        assertEquals(400, register(token, PASSWORD));
    }

    @Test
    void rejectsExpiredVerificationAndRevokedInviteWithoutCreatingAnAccount() throws Exception {
        var expired = issue();
        String first = "expired@example.test";
        assertEquals(202, request(expired.code(), first));
        jdbc.update("""
                UPDATE registration_verifications
                SET requested_at = statement_timestamp() - INTERVAL '2 hours',
                    expires_at = statement_timestamp() - INTERVAL '1 hour'
                WHERE invitation_id = ?
                """, expired.id());
        assertEquals(400, register(tokenSentTo(first), PASSWORD));
        assertFalse(exists(first));

        var revoked = issue();
        String second = "revoked@example.test";
        assertEquals(202, request(revoked.code(), second));
        assertTrue(invitations.revoke(adminId, revoked.id()));
        assertEquals(400, register(tokenSentTo(second), PASSWORD));
        assertFalse(exists(second));
    }

    @Test
    void throttlesResendAndInvalidatesReplacedVerification() throws Exception {
        var invitation = issue();
        String first = "first@example.test";
        String second = "second@example.test";
        assertEquals(202, request(invitation.code(), first));
        assertEquals(202, request(invitation.code(), second));
        assertNull(messages.get(second));
        jdbc.update("UPDATE registration_verifications SET requested_at = requested_at - INTERVAL '61 seconds' "
                + "WHERE invitation_id = ?", invitation.id());
        assertEquals(202, request(invitation.code(), second));
        assertEquals(400, register(tokenSentTo(first), PASSWORD));
        assertEquals(201, register(tokenSentTo(second), PASSWORD));
        assertFalse(exists(first));
    }

    @Test
    void invalidInvitationDoesNotSendMail() throws Exception {
        String address = "invalid-invite@example.test";
        assertEquals(202, request(IdentityToken.generate(), address));
        assertNull(messages.get(address));
        assertEquals(400, request(IdentityToken.generate(), "invalid\r\n@example.test"));
    }

    @Test
    void doesNotExposeProviderErrorsWhenVerificationDeliveryIsRejected() throws Exception {
        var invitation = issue();
        var response = post("/register/verify-email",
                Map.of("invitationCode", invitation.code(), "email", REJECTED_RECIPIENT));
        assertNotNull(messages.get(REJECTED_RECIPIENT));
        assertEquals(503, response.statusCode());
        assertTrue(response.body().contains("Verification email could not be sent."));
        assertFalse(response.body().contains(PROVIDER_ERROR));
        assertFalse(exists(REJECTED_RECIPIENT));
    }

    @Test
    void pausingRegistrationBlocksPendingTokensWithoutBlockingSignInOrRecovery() throws Exception {
        String existing = "maintenance-recovery@example.test";
        assertEquals(202, request(issue().code(), existing));
        assertEquals(201, register(tokenSentTo(existing), PASSWORD));
        messages.remove(existing);
        String invitee = "paused-invite@example.test";
        assertEquals(202, request(issue().code(), invitee));
        String pendingToken = tokenSentTo(invitee);
        String blocked = "blocked-verification@example.test";

        try {
            jdbc.update("UPDATE site_settings SET registration_paused = true WHERE id = 1");
            assertEquals(503, request(issue().code(), blocked));
            assertEquals(503, register(pendingToken, PASSWORD));
            assertNull(messages.get(blocked));
            assertFalse(exists(invitee));

            jdbc.update("UPDATE site_settings SET registration_paused = false, maintenance_mode = true WHERE id = 1");
            assertEquals(503, request(issue().code(), blocked));
            assertEquals(503, register(pendingToken, PASSWORD));
            assertEquals(200, post("/login", Map.of("email", existing, "password", PASSWORD)).statusCode());
            assertEquals(204, post("/logout", Map.of()).statusCode());
            assertEquals(202, post("/password-reset/request", Map.of("email", existing)).statusCode());
            JsonNode reset = null;
            for (int attempt = 0; reset == null && attempt < 100; attempt++) {
                Thread.sleep(50);
                reset = messages.get(existing);
            }
            assertNotNull(reset);
            String link = reset.path("text").stringValue().lines().filter(line -> line.startsWith("https://"))
                    .findFirst().orElseThrow();
            String token = URI.create(link).getFragment().substring("token=".length());
            assertEquals(204, post("/password-reset/confirm", Map.of("token", token, "password", "maintenance-new-password"))
                    .statusCode());
        } finally {
            jdbc.update("UPDATE site_settings SET registration_paused = false, maintenance_mode = false WHERE id = 1");
        }
        assertEquals(201, register(pendingToken, PASSWORD));
        assertTrue(exists(invitee));
    }

    @Test
    void systemMailObservationTracksAcceptanceFailureAndStalenessWithoutMessageData() throws Exception {
        var delivery = context.getBean(AccountMailDelivery.class);
        assertEquals(202, request(issue().code(), "accepted-observation@example.test"));
        var accepted = delivery.snapshot(java.time.OffsetDateTime.now());
        assertEquals(AccountMailDelivery.Transport.RESEND, accepted.transport());
        assertEquals(AccountMailDelivery.State.ACCEPTED, accepted.registration().status());
        assertEquals(503, request(issue().code(), REJECTED_RECIPIENT));
        var failed = delivery.snapshot(java.time.OffsetDateTime.now());
        assertEquals(AccountMailDelivery.State.FAILED, failed.registration().status());
        assertNotNull(failed.registration().observedAt());
        var stale = delivery.snapshot(failed.registration().observedAt().plusHours(25));
        assertEquals(AccountMailDelivery.State.STALE, stale.registration().status());
        assertEquals(AccountMailDelivery.State.FAILED, stale.registration().lastResult());
        String payload = json.writeValueAsString(failed);
        for (String secret : new String[]{REJECTED_RECIPIENT, FROM, "fixture-key", PROVIDER_ERROR}) {
            assertFalse(payload.contains(secret));
        }
    }

    @Test
    void sendsAResetLinkThroughResendAndAcceptsItOnce() throws Exception {
        String address = "resend-reset@example.test";
        assertEquals(202, request(issue().code(), address));
        assertEquals(201, register(tokenSentTo(address), PASSWORD));
        messages.remove(address);

        var response = post("/password-reset/request", Map.of("email", address));
        assertEquals(202, response.statusCode());
        assertTrue(response.body().isEmpty());
        JsonNode mail = null;
        for (int i = 0; mail == null && i < 100; i++) {
            Thread.sleep(50);
            mail = messages.get(address);
        }
        assertNotNull(mail);
        assertEquals(FROM, mail.path("from").stringValue());
        assertEquals("Reset your AfterFrame password", mail.path("subject").stringValue());
        URI link = mail.path("text").stringValue().lines().filter(line -> line.startsWith("https://"))
                .map(URI::create).findFirst().orElseThrow();
        assertEquals("https://trial.example.test/reset-password", link.toString().split("#", 2)[0]);
        assertTrue(link.getFragment().startsWith("token="));
        String token = link.getFragment().substring("token=".length());
        var reset = Map.of("token", token, "password", "resend-new-pass");
        assertEquals(204, post("/password-reset/confirm", reset).statusCode());
        assertEquals(400, post("/password-reset/confirm", reset).statusCode());
        assertEquals(200, post("/login", Map.of("email", address, "password", "resend-new-pass")).statusCode());
        assertEquals(204, post("/logout", Map.of()).statusCode());
        assertEquals(AccountMailDelivery.State.ACCEPTED, context.getBean(AccountMailDelivery.class)
                .snapshot(java.time.OffsetDateTime.now()).passwordReset().status());
    }

    private static InvitationService.IssuedInvitation issue() {
        return invitations.issue(adminId, Instant.now().plusSeconds(3600));
    }

    private static int request(String invite, String email) throws Exception {
        return post("/register/verify-email", Map.of("invitationCode", invite, "email", email)).statusCode();
    }

    private static int register(String token, String password) throws Exception {
        return post("/register", Map.of("verificationToken", token, "password", password)).statusCode();
    }

    private static HttpResponse<String> post(String suffix, Map<String, String> body) throws Exception {
        var tokenResponse = http.send(HttpRequest.newBuilder(URI.create(authUrl + "/csrf")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, tokenResponse.statusCode());
        var csrf = json.readTree(tokenResponse.body());
        var request = HttpRequest.newBuilder(URI.create(authUrl + suffix)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header(csrf.path("headerName").stringValue(), csrf.path("token").stringValue())
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static boolean exists(String address) {
        return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users WHERE email = ?)", Boolean.class, address);
    }

    private static String tokenSentTo(String address) {
        JsonNode message = messages.get(address);
        assertNotNull(message);
        assertEquals(FROM, message.path("from").stringValue());
        assertEquals("Verify your email for AfterFrame", message.path("subject").stringValue());
        return message.path("text").stringValue().lines().filter(IdentityToken::wellFormed).findFirst().orElseThrow();
    }
}
