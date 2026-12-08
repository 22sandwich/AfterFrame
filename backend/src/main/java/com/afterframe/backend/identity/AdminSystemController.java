package com.afterframe.backend.identity;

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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/system")
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AdminSystemController {
    private final AdminSystemStatus status;

    AdminSystemController(AdminSystemStatus status) {
        this.status = status;
    }

    @GetMapping
    ResponseEntity<AdminSystemStatus.Summary> summary() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(status.summary());
    }

    @PostMapping("/recovery-evidence")
    ResponseEntity<Recorded> record(@RequestBody AdminSystemStatus.Submission evidence, HttpServletRequest request,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal actor) {
        var session = request.getSession(false);
        if (session == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        long id = status.record(actor.id(), session.getId(), evidence);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(new Recorded(id));
    }

    record Recorded(long id) {}
}
