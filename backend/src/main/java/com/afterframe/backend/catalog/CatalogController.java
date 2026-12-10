package com.afterframe.backend.catalog;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
@Profile("local-db & !wikidata-import")
class CatalogController {
    private final CatalogQueries catalog;

    CatalogController(CatalogQueries catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/movies/browse")
    CatalogQueries.CatalogPage browse(@RequestParam(defaultValue = "MOVIE") String mediaType,
                                     @RequestParam(defaultValue = "latest") String sort,
                                     @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "6") int size) {
        validatePage(page, size);
        return catalog.browse(mediaType, sort, page, size);
    }

    @GetMapping("/movies")
    CatalogQueries.CatalogPage search(@RequestParam String query,
                                   @RequestParam(required = false) Integer year,
                                   @RequestParam(defaultValue = "ALL") String mediaType,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "25") int size) {
        String keyword = query.strip();
        if (keyword.isEmpty() || keyword.codePointCount(0, keyword.length()) > 120
                || keyword.codePoints().anyMatch(Character::isISOControl)) {
            throw badRequest("Enter a search term of 1 to 120 characters without control characters.");
        }
        if (year != null && year < 1) {
            throw badRequest("Year must be positive.");
        }
        validatePage(page, size);
        return catalog.search(keyword, year, mediaType, page, size);
    }

    @GetMapping("/movies/{id}")
    CatalogQueries.FilmDetails movie(@PathVariable long id) {
        validateId(id);
        return catalog.movie(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "That film was not found in the AfterFrame catalog."));
    }

    @GetMapping("/directors/{id}/movies")
    CatalogQueries.DirectorDetails director(@PathVariable long id,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "25") int size) {
        validateId(id);
        validatePage(page, size);
        return catalog.director(id, page, size).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "That director was not found in the AfterFrame catalog."));
    }

    private static void validateId(long id) {
        if (id < 1) {
            throw badRequest("Catalog ID must be positive.");
        }
    }

    private static void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw badRequest("Page must be zero or greater. Size must be between 1 and 100.");
        }
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }
}
