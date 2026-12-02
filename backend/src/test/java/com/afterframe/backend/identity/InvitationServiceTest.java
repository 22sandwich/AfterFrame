package com.afterframe.backend.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.afterframe.backend.AfterFrameBackendApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
class InvitationServiceTest {
    @Container
    private static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            "postgres@sha256:e3d24f6906d0760bf4da0dae872415391ededefad23fd471c47dc53b0ddf3c42");
    private static ConfigurableApplicationContext context;
    private static JdbcTemplate jdbc;
    private static InvitationService invitations;
    private static long admin;
    private static long member;
    private static long disabledAdmin;

    @BeforeAll
    static void startService() {
        var application = new SpringApplication(AfterFrameBackendApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setRegisterShutdownHook(false);
        context = application.run("--spring.profiles.active=local-db", "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(), "--spring.datasource.password=" + postgres.getPassword());
        jdbc = context.getBean(JdbcTemplate.class);
        invitations = context.getBean(InvitationService.class);
        admin = insertUser("admin@example.test", "ADMIN", "ACTIVE");
        member = insertUser("member@example.test", "MEMBER", "ACTIVE");
        disabledAdmin = insertUser("disabled@example.test", "ADMIN", "DISABLED");
    }

    @AfterAll
    static void stopService() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void onlyActiveAdministratorsMayIssueOrRevokeInvitations() throws Exception {
        var issued = issueInvitation();
        assertTrue(issued.code().matches("[A-Za-z0-9_-]{43}"));
        assertFalse(issued.toString().contains(issued.code()));
        assertArrayEquals(digest(issued.code()), jdbc.queryForObject(
                "SELECT code_hash FROM invitations WHERE id = ?", byte[].class, issued.id()));
        for (long actor : List.of(member, disabledAdmin, Long.MAX_VALUE)) {
            assertThrows(InvitationService.InvitationAdministrationDeniedException.class,
                    () -> invitations.issue(actor, expiresInAnHour()));
            assertThrows(InvitationService.InvitationAdministrationDeniedException.class,
                    () -> invitations.revoke(actor, issued.id()));
        }
        assertThrows(IllegalArgumentException.class, () -> invitations.issue(admin, Instant.EPOCH));
        assertTrue(invitations.revoke(admin, issued.id()));
        assertFalse(invitations.revoke(admin, issued.id()));
        assertInvalid(issued.code(), "revoked@example.test");
    }

    @Test
    void rejectsMissingMalformedUnknownAndExpiredInvitations() throws Exception {
        assertInvalid(null, "missing@example.test");
        assertInvalid("malformed", "malformed@example.test");
        assertInvalid("a".repeat(43), "unknown@example.test");
        String code = "b".repeat(43);
        jdbc.update("""
                INSERT INTO invitations (code_hash, created_by, created_at, expires_at)
                VALUES (?, ?, CURRENT_TIMESTAMP - INTERVAL '2 days', CURRENT_TIMESTAMP - INTERVAL '1 day')
                """, digest(code), admin);
        assertInvalid(code, "expired@example.test");
    }

    @Test
    void duplicateEmailLeavesTheInvitationAvailableForAnotherAccount() {
        var issued = issueInvitation();
        assertThrows(InvitationService.AccountAlreadyExistsException.class,
                () -> register(issued.code(), "Member@Example.Test"));
        assertNull(usedBy(issued.id()));

        long userId = register(issued.code(), "replacement@example.test");
        assertEquals(userId, usedBy(issued.id()));
        assertEquals("MEMBER", jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, userId));
        assertFalse(invitations.revoke(admin, issued.id()));
        assertInvalid(issued.code(), "reuse@example.test");
    }

    @Test
    void failedRedemptionUpdateRollsBackTheAccountInsert() {
        var issued = issueInvitation();
        // Simulate a database constraint failure on the final write, after the account has been inserted.
        jdbc.execute("ALTER TABLE invitations ADD CONSTRAINT fixture_reject_redemption CHECK (id <> "
                + issued.id() + " OR used_at IS NULL)");
        try {
            assertThrows(DataIntegrityViolationException.class, () -> register(issued.code(), "rollback@example.test"));
            assertEquals(0, countUsers("rollback@example.test"));
            assertNull(usedBy(issued.id()));
        } finally {
            jdbc.execute("ALTER TABLE invitations DROP CONSTRAINT fixture_reject_redemption");
        }
    }

    @Test
    void concurrentRedemptionsCreateOnlyOneAccount() throws Exception {
        var issued = issueInvitation();
        var start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var left = executor.submit(() -> redeemConcurrently(start, issued.code(), "left@example.test"));
            var right = executor.submit(() -> redeemConcurrently(start, issued.code(), "right@example.test"));
            var successes = List.of(left.get(10, TimeUnit.SECONDS), right.get(10, TimeUnit.SECONDS)).stream()
                    .flatMap(Optional::stream).toList();
            assertEquals(1, successes.size());
            assertEquals(successes.getFirst(), usedBy(issued.id()));
        }
        assertEquals(1, countUsers("left@example.test") + countUsers("right@example.test"));
    }

    private Optional<Long> redeemConcurrently(CyclicBarrier start, String code, String email) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            return Optional.of(register(code, email));
        } catch (InvitationService.InvalidInvitationException exception) {
            return Optional.empty();
        }
    }

    private void assertInvalid(String code, String email) {
        assertThrows(InvitationService.InvalidInvitationException.class, () -> register(code, email));
        assertEquals(0, countUsers(email));
    }

    private long countUsers(String email) {
        return jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Long.class, email);
    }

    private Long usedBy(long id) {
        return jdbc.queryForObject("SELECT used_by FROM invitations WHERE id = ?", Long.class, id);
    }

    private long register(String code, String email) {
        return invitations.registerVerifiedAccount(code, email, Instant.now(), "fixture-hash");
    }

    private InvitationService.IssuedInvitation issueInvitation() {
        return invitations.issue(admin, expiresInAnHour());
    }

    private static Instant expiresInAnHour() {
        return Instant.now().plus(1, ChronoUnit.HOURS);
    }

    private static byte[] digest(String code) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.US_ASCII));
    }

    private static long insertUser(String email, String role, String status) {
        return jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, email_verified_at, role, status)
                VALUES (?, 'fixture-hash', CURRENT_TIMESTAMP, ?, ?) RETURNING id
                """, Long.class, email, role, status);
    }
}
