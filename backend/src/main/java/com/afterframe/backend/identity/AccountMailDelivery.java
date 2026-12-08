package com.afterframe.backend.identity;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AccountMailDelivery {
    private static final Logger log = LoggerFactory.getLogger(AccountMailDelivery.class);
    private static final Duration MAX_OBSERVATION_AGE = Duration.ofHours(24);
    private final JdbcClient jdbc;
    private final MailSender sender;
    private final Transport transport;
    private final boolean registrationEnabled;
    private final boolean resetEnabled;

    AccountMailDelivery(JdbcClient jdbc, ObjectProvider<MailSender> mail,
            @Value("${afterframe.registration.enabled:false}") boolean registrationEnabled,
            @Value("${afterframe.password-reset.enabled:false}") boolean resetEnabled) {
        this.jdbc = jdbc;
        this.sender = mail.getIfAvailable();
        this.registrationEnabled = registrationEnabled;
        this.resetEnabled = resetEnabled;
        if (sender == null && (registrationEnabled || resetEnabled)) {
            throw new IllegalStateException("Configure an account mail transport before enabling registration or password reset.");
        }
        this.transport = switch (sender) {
            case null -> Transport.NONE;
            case ResendMailSender ignored -> Transport.RESEND;
            case JavaMailSender ignored -> Transport.SMTP;
            default -> Transport.OTHER;
        };
    }

    void send(Flow flow, SimpleMailMessage message) {
        boolean accepted = false;
        try {
            sender.send(message);
            accepted = true;
        } finally {
            record(flow, accepted, OffsetDateTime.now(ZoneOffset.UTC));
        }
    }

    private void record(Flow flow, boolean accepted, OffsetDateTime observedAt) {
        try {
            jdbc.sql("""
                    INSERT INTO account_mail_observations (flow, transport, accepted, observed_at)
                    VALUES (:flow, :transport, :accepted, :time)
                    ON CONFLICT (flow, transport) DO UPDATE
                    SET accepted = EXCLUDED.accepted, observed_at = EXCLUDED.observed_at
                    WHERE account_mail_observations.observed_at <= EXCLUDED.observed_at
                    """).param("flow", flow.name()).param("transport", transport.name())
                    .param("accepted", accepted).param("time", observedAt).update();
        } catch (DataAccessException unavailable) {
            // An observation failure must not change the original delivery result.
            log.warn("Could not record the account mail delivery result.");
        }
    }

    Snapshot snapshot(OffsetDateTime now) {
        return new Snapshot(transport, status(Flow.REGISTRATION, registrationEnabled, now),
                status(Flow.PASSWORD_RESET, resetEnabled, now));
    }

    private FlowStatus status(Flow flow, boolean enabled, OffsetDateTime now) {
        if (!enabled) return new FlowStatus(State.DISABLED, null, null);
        try {
            var observation = jdbc.sql("""
                    SELECT accepted, observed_at FROM account_mail_observations WHERE flow = :flow AND transport = :transport
                    """).param("flow", flow.name()).param("transport", transport.name()).query(Observation.class).optional();
            return observation.map(item -> {
                State current = item.accepted() ? State.ACCEPTED : State.FAILED;
                State state = item.observedAt().plus(MAX_OBSERVATION_AGE).isBefore(now) ? State.STALE : current;
                return new FlowStatus(state, current, item.observedAt());
            }).orElse(new FlowStatus(State.UNKNOWN, null, null));
        } catch (DataAccessException unavailable) {
            return new FlowStatus(State.UNKNOWN, null, null);
        }
    }

    enum Flow { REGISTRATION, PASSWORD_RESET }
    enum Transport { NONE, RESEND, SMTP, OTHER }
    enum State { DISABLED, UNKNOWN, ACCEPTED, FAILED, STALE }
    private record Observation(boolean accepted, OffsetDateTime observedAt) {}
    record FlowStatus(State status, State lastResult, OffsetDateTime observedAt) {}
    record Snapshot(Transport transport, FlowStatus registration, FlowStatus passwordReset) {}
}
