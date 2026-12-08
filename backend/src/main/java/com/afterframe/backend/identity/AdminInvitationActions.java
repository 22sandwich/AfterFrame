package com.afterframe.backend.identity;

import java.time.Instant;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
class AdminInvitationActions {
    private final InvitationService invitations;
    private final AdminConfirmations confirmations;
    private final AdminAudit audit;

    AdminInvitationActions(InvitationService invitations, AdminConfirmations confirmations, AdminAudit audit) {
        this.invitations = invitations;
        this.confirmations = confirmations;
        this.audit = audit;
    }

    @Transactional
    public InvitationService.IssuedInvitation issue(long actorId, Instant expiresAt) {
        var issued = invitations.issue(actorId, expiresAt);
        audit.record(actorId, AdminAction.ISSUE_INVITATION, issued.id(), AdminAudit.Result.SUCCEEDED, UUID.randomUUID());
        return issued;
    }

    @Transactional
    public void revoke(long actorId, long invitationId, String sessionId, String token) {
        confirmations.consume(actorId, sessionId, AdminAction.REVOKE_INVITATION, invitationId, token);
        if (!invitations.revoke(actorId, invitationId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The invitation is no longer active.");
        }
        audit.record(actorId, AdminAction.REVOKE_INVITATION, invitationId, AdminAudit.Result.SUCCEEDED, UUID.randomUUID());
    }
}
