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
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class SiteSettingsController {
    private final SiteSettings settings;

    SiteSettingsController(SiteSettings settings) {
        this.settings = settings;
    }

    @GetMapping("/api/site/status")
    ResponseEntity<SiteSettings.PublicStatus> publicStatus() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(settings.publicStatus());
    }

    @GetMapping("/api/admin/settings")
    ResponseEntity<SiteSettings.AdminStatus> current() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(settings.adminStatus());
    }

    @PostMapping("/api/admin/settings")
    ResponseEntity<SiteSettings.AdminStatus> change(@RequestBody SiteSettings.Change input, HttpServletRequest request,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal actor) {
        var session = request.getSession(false);
        if (session == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(settings.change(actor.id(), session.getId(), input));
    }
}
