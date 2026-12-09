package com.afterframe.backend.identity;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers(disabledWithoutDocker = true)
class IdentitySchemaTest {
    @Container
    private static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            "postgres@sha256:e3d24f6906d0760bf4da0dae872415391ededefad23fd471c47dc53b0ddf3c42");
    private static JdbcTemplate jdbc;
    private static long issuer;
    private static long member;

    @BeforeAll
    static void upgradeCatalogDatabase() {
        var dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        Flyway.configure().dataSource(dataSource).target("2").load().migrate();
        jdbc.update("INSERT INTO movies (title, year) VALUES ('Migration fixture', 2001)");

        var flyway = Flyway.configure().dataSource(dataSource).target("3").load();
        assertEquals(1, flyway.migrate().migrationsExecuted);
        assertEquals(0, flyway.migrate().migrationsExecuted);
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM users", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM invitations", Long.class));
        assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM movies WHERE title = 'Migration fixture'", Long.class));

        issuer = jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, email_verified_at, role)
                VALUES ('issuer@example.test', 'fixture-hash', CURRENT_TIMESTAMP, 'ADMIN')
                RETURNING id
                """, Long.class);
        member = jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, email_verified_at)
                VALUES ('member@example.test', 'fixture-hash', CURRENT_TIMESTAMP)
                RETURNING id
                """, Long.class);
        Flyway.configure().dataSource(dataSource).target("10").load().migrate();
        var auditSchema = Flyway.configure().dataSource(dataSource).target("11").load();
        assertEquals(1, auditSchema.migrate().migrationsExecuted);
        var catalogEdits = Flyway.configure().dataSource(dataSource).target("12").load();
        assertEquals(1, catalogEdits.migrate().migrationsExecuted);
        var importJobs = Flyway.configure().dataSource(dataSource).target("13").load();
        assertEquals(1, importJobs.migrate().migrationsExecuted);
        var assets = Flyway.configure().dataSource(dataSource).target("14").load();
        assertEquals(1, assets.migrate().migrationsExecuted);
        var aiUsage = Flyway.configure().dataSource(dataSource).target("15").load();
        assertEquals(1, aiUsage.migrate().migrationsExecuted);
        var system = Flyway.configure().dataSource(dataSource).target("16").load();
        assertEquals(1, system.migrate().migrationsExecuted);
        var settings = Flyway.configure().dataSource(dataSource).target("17").load();
        assertEquals(1, settings.migrate().migrationsExecuted);
        var recommendationMetadata = Flyway.configure().dataSource(dataSource).target("18").load();
        assertEquals(1, recommendationMetadata.migrate().migrationsExecuted);
        var aiCache = Flyway.configure().dataSource(dataSource).target("19").load();
        assertEquals(1, aiCache.migrate().migrationsExecuted);
        var posters = Flyway.configure().dataSource(dataSource).target("20").load();
        assertEquals(1, posters.migrate().migrationsExecuted);
        var trgm = Flyway.configure().dataSource(dataSource).target("21").load();
        assertEquals(1, trgm.migrate().migrationsExecuted);
        var aiQuota = Flyway.configure().dataSource(dataSource).target("22").load();
        assertEquals(1, aiQuota.migrate().migrationsExecuted);
        var portraits = Flyway.configure().dataSource(dataSource).target("23").load();
        assertEquals(1, portraits.migrate().migrationsExecuted);
        var locales = Flyway.configure().dataSource(dataSource).target("24").load();
        assertEquals(1, locales.migrate().migrationsExecuted);
        var directorPrefs = Flyway.configure().dataSource(dataSource).target("25").load();
        assertEquals(1, directorPrefs.migrate().migrationsExecuted);
        var friendships = Flyway.configure().dataSource(dataSource).target("26").load();
        assertEquals(1, friendships.migrate().migrationsExecuted);
        var ratingsShare = Flyway.configure().dataSource(dataSource).target("27").load();
        assertEquals(1, ratingsShare.migrate().migrationsExecuted);
        var matchConsent = Flyway.configure().dataSource(dataSource).target("28").load();
        assertEquals(1, matchConsent.migrate().migrationsExecuted);
        var directorTrgm = Flyway.configure().dataSource(dataSource).target("29").load();
        assertEquals(1, directorTrgm.migrate().migrationsExecuted);
        var directorAliases = Flyway.configure().dataSource(dataSource).target("30").load();
        assertEquals(1, directorAliases.migrate().migrationsExecuted);
        var zhLocale = Flyway.configure().dataSource(dataSource).target("31").load();
        assertEquals(1, zhLocale.migrate().migrationsExecuted);
        var invitePerm = Flyway.configure().dataSource(dataSource).target("32").load();
        assertEquals(1, invitePerm.migrate().migrationsExecuted);
        var collections = Flyway.configure().dataSource(dataSource).target("33").load();
        assertEquals(1, collections.migrate().migrationsExecuted);
        var dna = Flyway.configure().dataSource(dataSource).target("34").load();
        assertEquals(1, dna.migrate().migrationsExecuted);
        var grids = Flyway.configure().dataSource(dataSource).target("35").load();
        assertEquals(1, grids.migrate().migrationsExecuted);
        var current = Flyway.configure().dataSource(dataSource).load();
        assertEquals(1, current.migrate().migrationsExecuted);
        assertEquals(0, current.migrate().migrationsExecuted);
        assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM movies WHERE title = 'Migration fixture'", Long.class));
        assertEquals(2L, jdbc.queryForObject("SELECT count(*) FROM users", Long.class));
        assertEquals(3L, jdbc.queryForObject("SELECT count(*) FROM catalog_assets WHERE state = 'APPROVED'", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT revision FROM ai_application_policy WHERE id = 1", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM ai_request_ledger", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM system_recovery_evidence", Long.class));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM site_settings WHERE revision = 0 AND NOT registration_paused AND NOT maintenance_mode
                """, Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM movie_features", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM movie_imdb_ratings", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM user_ai_recommendation_cache", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM movie_posters", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM director_portraits", Long.class));
    }

    @Test
    void auditEventsCannotBeEditedOrDeleted() {
        jdbc.update("""
                INSERT INTO admin_audit_events (actor_id, action, target_type, target_id, result, request_id)
                VALUES (?, 'REVOKE_INVITATION', 'INVITATION', 11, 'SUCCEEDED', gen_random_uuid())
                """, issuer);
        assertThrows(DataAccessException.class, () -> jdbc.update("UPDATE admin_audit_events SET target_id = 12"));
        assertThrows(DataAccessException.class, () -> jdbc.update("DELETE FROM admin_audit_events"));
        assertThrows(DataAccessException.class, () -> jdbc.execute("TRUNCATE admin_audit_events"));
        assertEquals(11L, jdbc.queryForObject("SELECT target_id FROM admin_audit_events", Long.class));
    }

    @Test
    void requiresVerifiedEmailAndRejectsCaseVariantOfExistingAccount() {
        assertEquals("MEMBER", jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, member));
        assertThrows(DuplicateKeyException.class, () -> jdbc.update("""
                INSERT INTO users (email, password_hash, email_verified_at)
                VALUES ('Member@Example.Test', 'fixture-hash', CURRENT_TIMESTAMP)
                """));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO users (email, password_hash)
                VALUES ('unverified@example.test', 'fixture-hash')
                """));
    }

    @Test
    void requiresUniqueFixedLengthInvitationDigests() {
        insertInvitation("10");
        assertThrows(DuplicateKeyException.class, () -> insertInvitation("10"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO invitations (code_hash, created_by, expires_at)
                VALUES (decode('10', 'hex'), ?, CURRENT_TIMESTAMP + INTERVAL '1 day')
                """, issuer));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO invitations (code_hash, created_by, expires_at)
                VALUES (decode(repeat('11', 32), 'hex'), ?, CURRENT_TIMESTAMP)
                """, issuer));
    }

    @Test
    void recordsRedemptionOnlyWithAnAccountAndAValidTimestamp() {
        long id = insertInvitation("20");
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                UPDATE invitations SET used_at = created_at WHERE id = ?
                """, id));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                UPDATE invitations SET used_at = expires_at, used_by = ? WHERE id = ?
                """, member, id));

        long revoked = insertInvitation("21");
        jdbc.update("UPDATE invitations SET revoked_at = created_at WHERE id = ?", revoked);
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                UPDATE invitations SET used_at = created_at, used_by = ? WHERE id = ?
                """, member, revoked));

        assertEquals(1, jdbc.update("""
                UPDATE invitations SET used_at = created_at, used_by = ? WHERE id = ?
                """, member, id));
        long second = insertInvitation("22");
        assertThrows(DuplicateKeyException.class, () -> jdbc.update("""
                UPDATE invitations SET used_at = created_at, used_by = ? WHERE id = ?
                """, member, second));
    }

    private long insertInvitation(String digestByte) {
        return jdbc.queryForObject("""
                INSERT INTO invitations (code_hash, created_by, expires_at)
                VALUES (decode(repeat(?, 32), 'hex'), ?, CURRENT_TIMESTAMP + INTERVAL '1 day')
                RETURNING id
                """, Long.class, digestByte, issuer);
    }
}
