package com.afterframe.backend.identity;

import com.afterframe.backend.catalog.CatalogQueries;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class RecommendationCandidateController {
    private final CatalogQueries catalog;

    RecommendationCandidateController(CatalogQueries catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/api/me/recommendations/candidates")
    CatalogQueries.FilmPage candidates(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                       @RequestParam(required = false) String maxRuntimeMinutes,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "25") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Page must be zero or greater. Size must be between 1 and 100.");
        }
        return catalog.recommendationCandidates(member.id(), parseRuntimeLimit(maxRuntimeMinutes), page, size);
    }

    private static Integer parseRuntimeLimit(String value) {
        if (value == null) {
            return null;
        }
        try {
            int minutes = Integer.parseInt(value);
            if (minutes > 0) {
                return minutes;
            }
        } catch (NumberFormatException ignored) {
            // Use the same response for malformed values and out-of-range values.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Maximum runtime must be a positive whole number of minutes.");
    }
}
