package com.afterframe.backend.identity;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.afterframe.backend.AfterFrameBackendApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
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
    private static final String PASSWORD = "fixture long password";
    private static final String FROM = "afterframe@example.test";
    private static final JsonMapper json = JsonMapper.builder().build();
    private static final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private static ServletWebServerApplicationContext context;
    private static JdbcTemplate jdbc;
    private static String registrationUrl;
    private static String csrfUrl;
    private static InvitationService invitations;
    private static RecordingMailer mailer;
    private static long adminId;

    @BeforeAll
    static void startApplication() {
        var application = new SpringApplication(AfterFrameBackendApplication.class);
        application.addInitializers(context -> context.getBeanFactory()
                .registerSingleton("recordingMailer", new RecordingMailer()));
        application.setRegisterShutdownHook(false);
        context = (ServletWebServerApplicationContext) application.run("--server.port=0",
                "--spring.profiles.active=local-db", "--afterframe.registration.enabled=true",
                "--afterframe.registration.from=" + FROM,
                "--spring.datasource.url=" + postgres.getJdbcUrl(), "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword());
        registrationUrl = "http://127.0.0.1:" + context.getWebServer().getPort() + "/api/auth/register";
        csrfUrl = "http://127.0.0.1:" + context.getWebServer().getPort() + "/api/auth/csrf";
        jdbc = context.getBean(JdbcTemplate.class);
        invitations = context.getBean(InvitationService.class);
        mailer = context.getBean(RecordingMailer.class);
        adminId = jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, email_verified_at, role)
                VALUES ('admin@example.test', 'fixture-hash', CURRENT_TIMESTAMP, 'ADMIN') RETURNING id
                """, Long.class);
    }

    @AfterAll
    static void stopApplication() {
        http.close();
        if (context != null) context.close();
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
        assertEquals(400, register(token, "too short"));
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
        assertNull(mailer.messages.get(second));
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
        assertNull(mailer.messages.get(address));
        assertEquals(400, request(IdentityToken.generate(), "invalid\r\n@example.test"));
    }

    private static InvitationService.IssuedInvitation issue() {
        return invitations.issue(adminId, Instant.now().plusSeconds(3600));
    }

    private static int request(String invite, String email) throws Exception {
        return post("/verify-email", Map.of("invitationCode", invite, "email", email));
    }

    private static int register(String token, String password) throws Exception {
        return post("", Map.of("verificationToken", token, "password", password));
    }

    private static int post(String suffix, Map<String, String> body) throws Exception {
        var tokenResponse = http.send(HttpRequest.newBuilder(URI.create(csrfUrl)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, tokenResponse.statusCode());
        var csrf = json.readTree(tokenResponse.body());
        var request = HttpRequest.newBuilder(URI.create(registrationUrl + suffix)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header(csrf.path("headerName").stringValue(), csrf.path("token").stringValue())
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static boolean exists(String address) {
        return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users WHERE email = ?)", Boolean.class, address);
    }

    private static String tokenSentTo(String address) {
        SimpleMailMessage message = mailer.messages.get(address);
        assertNotNull(message);
        assertEquals(FROM, message.getFrom());
        return message.getText().lines().filter(IdentityToken::wellFormed).findFirst().orElseThrow();
    }

    static class RecordingMailer implements MailSender {
        private final Map<String, SimpleMailMessage> messages = new ConcurrentHashMap<>();

        @Override
        public void send(SimpleMailMessage message) {
            messages.put(message.getTo()[0], new SimpleMailMessage(message));
        }

        @Override
        public void send(SimpleMailMessage... messages) {
            for (SimpleMailMessage message : messages) send(message);
        }
    }
}
