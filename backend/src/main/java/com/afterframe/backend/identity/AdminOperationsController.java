package com.afterframe.backend.identity;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AdminOperationsController {
    private final AdminAudit audit;
    private final AdminConfirmations confirmations;

    AdminOperationsController(AdminAudit audit, AdminConfirmations confirmations) {
        this.audit = audit;
        this.confirmations = confirmations;
    }

    @GetMapping("/audit-logs")
    ResponseEntity<AdminAudit.Page> auditLogs(@RequestParam(required = false) AdminAction action,
            @RequestParam(required = false) Long actorId, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long beforeId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(audit.list(action, actorId, from, to, beforeId));
    }

    @PostMapping("/confirmations")
    ResponseEntity<AdminConfirmations.Issued> confirm(
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal administrator, HttpServletRequest request,
            @RequestBody ConfirmationRequest details) {
        var session = request.getSession(false);
        if (session == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        var signedIn = (Instant) session.getAttribute(AdminConfirmations.SIGNED_IN_AT);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(confirmations.issue(administrator.id(), session.getId(), signedIn, details.action(), details.targetId()));
    }

    record ConfirmationRequest(AdminAction action, long targetId) {}
}
