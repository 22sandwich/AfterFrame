package com.afterframe.backend.identity;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class SiteSettings {
    private final JdbcClient jdbc;
    private final AdminConfirmations confirmations;
    private final AdminAudit audit;
    private final boolean registrationConfigured;

    SiteSettings(JdbcClient jdbc, AdminConfirmations confirmations, AdminAudit audit,
            @Value("${afterframe.registration.enabled:false}") boolean registrationConfigured) {
        this.jdbc = jdbc;
        this.confirmations = confirmations;
        this.audit = audit;
        this.registrationConfigured = registrationConfigured;
    }

    Settings current() {
        return jdbc.sql("""
                SELECT revision, registration_paused, maintenance_mode, announcement FROM site_settings WHERE id = 1
                """).query(Settings.class).single();
    }

    boolean maintenanceMode() {
        return jdbc.sql("SELECT maintenance_mode FROM site_settings WHERE id = 1").query(Boolean.class).single();
    }

    PublicStatus publicStatus() {
        var settings = current();
        return new PublicStatus(registrationConfigured && !settings.registrationPaused() && !settings.maintenanceMode(),
                settings.maintenanceMode(), settings.announcement());
    }

    AdminStatus adminStatus() {
        return new AdminStatus(registrationConfigured, current());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireRegistrationOpen() {
        // The shared lock lets concurrent invitations proceed while ordering them against policy changes.
        boolean open = jdbc.sql("""
                SELECT NOT registration_paused AND NOT maintenance_mode FROM site_settings WHERE id = 1 FOR SHARE
                """).query(Boolean.class).single();
        if (!registrationConfigured || !open) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Invitation registration is temporarily paused.");
        }
    }

    @Transactional
    public AdminStatus change(long actor, String session, Change input) {
        if (input.revision() == null || input.revision() < 0 || input.revision() == Long.MAX_VALUE
                || input.registrationPaused() == null || input.maintenanceMode() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a revision and both site settings.");
        }
        String announcement = normalize(input.announcement());
        confirmations.consume(actor, session, AdminAction.CHANGE_SITE_SETTINGS, input.revision() + 1, input.token());
        var changed = jdbc.sql("""
                UPDATE site_settings SET revision = revision + 1, registration_paused = :registration,
                    maintenance_mode = :maintenance, announcement = :announcement
                WHERE id = 1 AND revision = :revision
                RETURNING revision, registration_paused, maintenance_mode, announcement
                """).param("registration", input.registrationPaused()).param("maintenance", input.maintenanceMode())
                .param("announcement", announcement).param("revision", input.revision()).query(Settings.class)
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "The settings changed. Reload this page and review the latest settings."));
        audit.record(actor, AdminAction.CHANGE_SITE_SETTINGS, 1, AdminAudit.Result.SUCCEEDED, UUID.randomUUID());
        return new AdminStatus(registrationConfigured, changed);
    }

    private static String normalize(String raw) {
        if (raw == null) return null;
        String text = raw.replace("\r\n", "\n").strip();
        if (text.length() > 500 || text.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t')) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter up to 500 characters of plain text.");
        }
        return text.isEmpty() ? null : text;
    }

    record Settings(long revision, boolean registrationPaused, boolean maintenanceMode, String announcement) {}
    record PublicStatus(boolean registrationOpen, boolean maintenanceMode, String announcement) {}
    record AdminStatus(boolean registrationConfigured, Settings settings) {}
    record Change(Long revision, Boolean registrationPaused, Boolean maintenanceMode, String announcement, String token) {}
}
