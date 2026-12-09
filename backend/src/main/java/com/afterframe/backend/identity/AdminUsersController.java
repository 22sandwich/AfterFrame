package com.afterframe.backend.identity;

import java.util.UUID;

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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/users")
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AdminUsersController {
    private final AdminUsers users;

    AdminUsersController(AdminUsers users) {
        this.users = users;
    }

    @GetMapping
    ResponseEntity<AdminUsers.Page> list(@RequestParam(required = false) String query,
            @RequestParam(required = false) AdminUsers.Status status, @RequestParam(required = false) Long beforeId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(users.list(query, status, beforeId));
    }

    @GetMapping("/{id}")
    ResponseEntity<AdminUsers.Entry> get(@PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(users.get(positive(id)));
    }

    @PostMapping("/{id}/disable")
    ResponseEntity<Void> disable(@PathVariable long id, @RequestBody ChangeRequest change, HttpServletRequest request,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal administrator) {
        return change(id, change, request, administrator, AdminAction.DISABLE_MEMBER);
    }

    @PostMapping("/{id}/restore")
    ResponseEntity<Void> restore(@PathVariable long id, @RequestBody ChangeRequest change, HttpServletRequest request,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal administrator) {
        return change(id, change, request, administrator, AdminAction.RESTORE_MEMBER);
    }

    @PutMapping("/{id}/ai-quota")
    ResponseEntity<AdminUsers.Entry> updateAiQuota(@PathVariable long id, @RequestBody AiQuotaRequest request,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal administrator) {
        AdminUsers.Entry updated = users.updateAiQuota(
                administrator.id(), administrator.credentialVersion(), positive(id), request.dailyLimit());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(updated);
    }

    @PutMapping("/{id}/invite-permission")
    ResponseEntity<AdminUsers.Entry> updateInvitePermission(@PathVariable long id,
            @RequestBody InvitePermissionRequest request,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal administrator) {
        if (request == null || request.canIssueInvitations() == null || request.invitationLimit() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Specify canIssueInvitations and invitationLimit.");
        }
        AdminUsers.Entry updated = users.updateInvitePermission(
                administrator.id(), administrator.credentialVersion(), positive(id),
                request.canIssueInvitations(), request.invitationLimit());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(updated);
    }

    private ResponseEntity<Void> change(long id, ChangeRequest change, HttpServletRequest request,
            IdentitySecurity.MemberPrincipal administrator, AdminAction action) {
        var session = request.getSession(false);
        if (session == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        users.change(administrator.id(), administrator.credentialVersion(), session.getId(), action,
                positive(id), change.token(), UUID.randomUUID());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static long positive(long id) {
        if (id < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a positive account ID.");
        return id;
    }

    record AiQuotaRequest(Integer dailyLimit) {}
    record InvitePermissionRequest(Boolean canIssueInvitations, Integer invitationLimit) {}

    record ChangeRequest(String token) {
        @Override
        public String toString() {
            return "ChangeRequest";
        }
    }
}
