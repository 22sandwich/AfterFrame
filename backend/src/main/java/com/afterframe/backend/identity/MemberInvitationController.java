package com.afterframe.backend.identity;

import java.time.Duration;
import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/me/invitations")
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class MemberInvitationController {
    private static final Duration MEMBER_INVITE_LIFETIME = Duration.ofDays(7);
    private final InvitationService invitations;

    MemberInvitationController(InvitationService invitations) {
        this.invitations = invitations;
    }

    @GetMapping
    ResponseEntity<InvitationService.MemberInvitationOverview> list(
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal member) {
        try {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(invitations.listForMember(member.id()));
        } catch (InvitationService.InvitationAdministrationDeniedException denied) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Active membership is required.");
        }
    }

    @PostMapping
    ResponseEntity<InvitationService.IssuedInvitation> issue(
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal member) {
        try {
            var issued = invitations.issueAsMember(member.id(), Instant.now().plus(MEMBER_INVITE_LIFETIME));
            return ResponseEntity.status(HttpStatus.CREATED)
                    .cacheControl(CacheControl.noStore())
                    .body(issued);
        } catch (InvitationService.InvitationAdministrationDeniedException denied) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "You do not have permission to generate invitation codes.");
        } catch (InvitationService.InvitationQuotaExceededException quota) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, quota.getMessage());
        }
    }

    @PostMapping("/{id}/revoke")
    ResponseEntity<Void> revoke(@PathVariable long id,
                                @AuthenticationPrincipal IdentitySecurity.MemberPrincipal member) {
        if (id < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a positive invitation ID.");
        }
        if (!invitations.revokeOwn(member.id(), id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Active invitation not found.");
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
