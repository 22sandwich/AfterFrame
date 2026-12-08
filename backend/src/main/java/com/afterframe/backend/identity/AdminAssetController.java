package com.afterframe.backend.identity;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/assets")
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AdminAssetController {
    private final AdminAssets assets;

    AdminAssetController(AdminAssets assets) {
        this.assets = assets;
    }

    @GetMapping("/coverage")
    ResponseEntity<AdminAssets.Coverage> coverage() {
        return uncached(assets.coverage());
    }

    @GetMapping
    ResponseEntity<AdminAssets.Page> list(@RequestParam(required = false) AdminAssets.State state,
            @RequestParam(required = false) Long beforeId) {
        return uncached(assets.list(state, beforeId));
    }

    @GetMapping("/{id}")
    ResponseEntity<AdminAssets.Asset> load(@PathVariable long id) {
        return uncached(assets.load(id));
    }

    @PostMapping
    ResponseEntity<AdminAssets.Asset> create(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal actor,
            @RequestBody AdminAssets.Candidate details) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(assets.create(actor.id(), details));
    }

    @PostMapping("/{id}/approve")
    ResponseEntity<AdminAssets.Asset> approve(@PathVariable long id, @RequestBody Review review,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal actor, HttpServletRequest request) {
        return review(id, review, actor, request, AdminAction.APPROVE_CATALOG_ASSET);
    }

    @PostMapping("/{id}/withdraw")
    ResponseEntity<AdminAssets.Asset> withdraw(@PathVariable long id, @RequestBody Review review,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal actor, HttpServletRequest request) {
        return review(id, review, actor, request, AdminAction.WITHDRAW_CATALOG_ASSET);
    }

    private ResponseEntity<AdminAssets.Asset> review(long id, Review review, IdentitySecurity.MemberPrincipal actor,
            HttpServletRequest request, AdminAction action) {
        var session = request.getSession(false);
        if (session == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return uncached(assets.review(actor.id(), session.getId(), id, review.token(), action));
    }

    private static <T> ResponseEntity<T> uncached(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);
    }

    record Review(String token) {}
}
