package com.afterframe.backend.identity;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
class AdminConfirmations {
    static final String SIGNED_IN_AT = AdminConfirmations.class.getName() + ".signedInAt";
    private static final Duration RECENT_SIGN_IN = Duration.ofMinutes(5);
    private final JdbcClient jdbc;

    AdminConfirmations(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Issued issue(long actorId, String sessionId, Instant signedIn, AdminAction action, long targetId) {
        if (action == null || action.changeKey == null || targetId < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a supported action and target.");
        }
        if (action.recentSignInRequired && (signedIn == null || !signedIn.isAfter(Instant.now().minus(RECENT_SIGN_IN)))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Sign in again before confirming this action.");
        }
        OffsetDateTime recentSignInUntil = action.recentSignInRequired
                ? signedIn.plus(RECENT_SIGN_IN).atOffset(ZoneOffset.UTC) : null;
        String requiredStatus = action.requiredMemberStatus();
        Long targetVersion = requiredStatus == null ? null : jdbc.sql("""
                SELECT credential_version FROM users WHERE id = :target AND role = 'MEMBER' AND status = :status
                """).param("target", targetId).param("status", requiredStatus).query(Long.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "The member status has changed."));

        jdbc.sql("DELETE FROM admin_action_confirmations WHERE expires_at <= statement_timestamp()").update();
        String token = IdentityToken.generate();
        OffsetDateTime expiresAt = jdbc.sql("""
                INSERT INTO admin_action_confirmations (actor_id, session_hash, token_hash, action,
                                                        target_id, change_key, expires_at)
                VALUES (:actor, :session, :token, :action, :target, :change,
                        LEAST(statement_timestamp() + interval '2 minutes', CAST(:recentSignInUntil AS timestamptz)))
                ON CONFLICT (actor_id, session_hash) DO UPDATE
                SET token_hash = EXCLUDED.token_hash, action = EXCLUDED.action, target_id = EXCLUDED.target_id,
                    change_key = EXCLUDED.change_key, expires_at = EXCLUDED.expires_at
                RETURNING expires_at
                """).param("actor", actorId).param("session", IdentityToken.digest(sessionId))
                .param("token", tokenDigest(token, targetVersion)).param("action", action.name())
                .param("target", targetId).param("change", action.changeKey).param("recentSignInUntil", recentSignInUntil)
                .query(OffsetDateTime.class).single();
        return new Issued(token, expiresAt);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(long actorId, String sessionId, AdminAction action, long targetId, String token) {
        consume(actorId, sessionId, action, targetId, token, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(long actorId, String sessionId, AdminAction action, long targetId, String token, Long targetVersion) {
        if (!IdentityToken.wellFormed(token) || (action.requiredMemberStatus() != null && targetVersion == null)) {
            throw invalid();
        }
        int deleted = jdbc.sql("""
                DELETE FROM admin_action_confirmations
                WHERE actor_id = :actor AND session_hash = :session AND token_hash = :token
                  AND action = :action AND target_id = :target AND change_key = :change
                  AND expires_at > clock_timestamp()
                """).param("actor", actorId).param("session", IdentityToken.digest(sessionId))
                .param("token", tokenDigest(token, targetVersion)).param("action", action.name())
                .param("target", targetId).param("change", action.changeKey).update();
        if (deleted != 1) throw invalid();
    }

    private static byte[] tokenDigest(String token, Long targetVersion) {
        return IdentityToken.digest(targetVersion == null ? token : token + ":" + targetVersion);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Confirm the action again before continuing.");
    }

    record Issued(String token, OffsetDateTime expiresAt) {
        @Override
        public String toString() {
            return "IssuedConfirmation";
        }
    }
}
