package com.afterframe.backend.identity;

import java.util.List;
import java.util.UUID;

import com.afterframe.backend.catalog.CatalogImports;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/catalog/imports")
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AdminCatalogImportController {
    private final CatalogImports imports;
    private final AdminConfirmations confirmations;
    private final AdminAudit audit;
    private final TransactionTemplate transactions;

    AdminCatalogImportController(CatalogImports imports, AdminConfirmations confirmations, AdminAudit audit,
            TransactionTemplate transactions) {
        this.imports = imports;
        this.confirmations = confirmations;
        this.audit = audit;
        this.transactions = transactions;
    }

    @GetMapping
    ResponseEntity<CatalogImports.Page> jobs(@RequestParam(required = false) Long beforeId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(imports.jobs(beforeId));
    }

    @GetMapping("/{id}")
    ResponseEntity<CatalogImports.Details> job(@PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(imports.details(id));
    }

    @PostMapping
    ResponseEntity<Created> preview(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal actor,
            @RequestBody PreviewRequest request) {
        long id = imports.create(actor.id(), request.qids());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(new Created(id));
    }

    @PostMapping("/{id}/resume")
    ResponseEntity<Void> resume(@PathVariable long id) {
        imports.resume(id);
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/{id}/apply")
    ResponseEntity<Void> apply(@PathVariable long id, @RequestBody ApplyRequest details, HttpServletRequest request,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal actor) {
        var session = request.getSession(false);
        if (session == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        transactions.executeWithoutResult(status -> {
            confirmations.consume(actor.id(), session.getId(), AdminAction.APPLY_CATALOG_IMPORT, id, details.token());
            imports.queueApply(id);
            audit.record(actor.id(), AdminAction.APPLY_CATALOG_IMPORT, id, AdminAudit.Result.SUCCEEDED, UUID.randomUUID());
        });
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
    }

    record PreviewRequest(List<String> qids) {}
    record ApplyRequest(String token) {}
    record Created(long id) {}
}
