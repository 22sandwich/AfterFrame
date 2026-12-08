package com.afterframe.backend.identity;

import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/admin/catalog")
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AdminCatalogController {
    private final AdminCatalog catalog;

    AdminCatalogController(AdminCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/movies")
    ResponseEntity<AdminCatalog.Page<AdminCatalog.Film>> films(@RequestParam(required = false) String query,
            @RequestParam(required = false) AdminCatalog.Quality quality, @RequestParam(required = false) Long beforeId) {
        return uncached(catalog.films(query, quality, beforeId));
    }

    @GetMapping("/directors")
    ResponseEntity<AdminCatalog.Page<AdminCatalog.Director>> directors(@RequestParam(required = false) String query,
            @RequestParam(required = false) Long beforeId) {
        return uncached(catalog.directors(query, beforeId));
    }

    @GetMapping("/movies/{id}")
    ResponseEntity<AdminCatalog.Film> film(@PathVariable long id) {
        return uncached(catalog.film(positive(id)));
    }

    @GetMapping("/directors/{id}")
    ResponseEntity<AdminCatalog.Director> director(@PathVariable long id) {
        return uncached(catalog.director(positive(id)));
    }

    @PatchMapping("/movies/{id}")
    ResponseEntity<AdminCatalog.Film> editFilm(@PathVariable long id, @RequestBody Map<String, JsonNode> changes,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal actor) {
        return uncached(catalog.editFilm(actor, positive(id), changes));
    }

    @PatchMapping("/directors/{id}")
    ResponseEntity<AdminCatalog.Director> editDirector(@PathVariable long id, @RequestBody Map<String, JsonNode> changes,
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal actor) {
        return uncached(catalog.editDirector(actor, positive(id), changes));
    }

    private static long positive(long id) {
        if (id < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a positive catalog ID.");
        return id;
    }

    private static <T> ResponseEntity<T> uncached(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);
    }
}
