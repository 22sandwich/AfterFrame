package com.afterframe.backend.identity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/invitations")
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AdminInvitationController {
    private static final Logger log = LoggerFactory.getLogger(AdminInvitationController.class);
    private final InvitationService invitations;

    AdminInvitationController(InvitationService invitations) {
        this.invitations = invitations;
    }

    @GetMapping
    InvitationService.InvitationPage list(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal administrator,
                                          @RequestParam(required = false) Long beforeId) {
        if (beforeId != null) requirePositiveId(beforeId);
        return invitations.list(administrator.id(), beforeId);
    }

    @PostMapping
    ResponseEntity<InvitationService.IssuedInvitation> issue(
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal administrator, @RequestBody IssueRequest request) {
        Instant expiresAt = Instant.now().plus(expiryHours(request.expiresInHours()), ChronoUnit.HOURS);
        var issued = invitations.issue(administrator.id(), expiresAt);
        log.info("Invitation {} issued by administrator account {}.", issued.id(), administrator.id());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(issued);
    }

    @PostMapping("/{id}/revoke")
    ResponseEntity<Void> revoke(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal administrator,
                                @PathVariable long id) {
        requirePositiveId(id);
        if (!invitations.revoke(administrator.id(), id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The invitation is no longer active.");
        }
        log.info("Invitation {} revoked by administrator account {}.", id, administrator.id());
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(InvitationService.InvitationAdministrationDeniedException.class)
    ProblemDetail adminAccessDenied() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "An active administrator is required.");
    }

    private static void requirePositiveId(long id) {
        if (id < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invitation ID must be positive.");
    }

    private static int expiryHours(BigDecimal value) {
        if (value != null) {
            try {
                int hours = value.intValueExact();
                if (hours > 0) return hours;
            } catch (ArithmeticException exception) {
                // Fall through to the same response for fractional and out-of-range values.
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a positive whole number of hours.");
    }

    record IssueRequest(BigDecimal expiresInHours) {}
}
