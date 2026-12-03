package com.afterframe.backend.identity;

import java.util.Locale;
import java.util.regex.Pattern;

import com.afterframe.backend.catalog.CatalogQueries;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class RecommendationCandidateController {
    private static final Pattern MINUTES_PROMPT = Pattern.compile(
            "recommend unwatched films within ([1-9][0-9]{0,9}) minutes?[.!?]?");
    private static final Pattern TWO_HOURS_PROMPT = Pattern.compile(
            "(?:recommend unwatched films within two hours[.!?]?|推荐两小时以内、我没看过的电影[。！？]?)");
    private final CatalogQueries catalog;
    private final OpenAiRecommendationInterpreter openAi;
    private final OpenAiRequestQuota quota;

    RecommendationCandidateController(CatalogQueries catalog, ObjectProvider<OpenAiRecommendationInterpreter> mode,
                                      OpenAiRequestQuota quota) {
        this.catalog = catalog;
        this.openAi = mode.getIfAvailable();
        this.quota = quota;
    }

    @GetMapping("/api/me/recommendations/candidates")
    CatalogQueries.RecommendationPage candidates(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                       @RequestParam(required = false) String maxRuntimeMinutes,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "25") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Page must be zero or greater. Size must be between 1 and 100.");
        }
        return catalog.recommendationCandidates(member.id(), parseRuntimeLimit(maxRuntimeMinutes), page, size);
    }

    @PostMapping("/api/me/recommendations/interpret")
    InterpretedConstraints interpret(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                    @RequestBody RecommendationRequest request) {
        String prompt = request.prompt();
        if (prompt == null || prompt.isBlank() || prompt.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a request of 1 to 300 characters.");
        }
        if (openAi != null) {
            quota.reserve(member.id());
            Integer runtime = openAi.interpret(prompt.strip());
            if (runtime == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Ask for unwatched films with a maximum runtime, such as within two hours.");
            }
            return new InterpretedConstraints(runtime);
        }
        String normalized = prompt.strip().toLowerCase(Locale.ROOT);
        if (TWO_HOURS_PROMPT.matcher(normalized).matches()) {
            return new InterpretedConstraints(120);
        }
        var match = MINUTES_PROMPT.matcher(normalized);
        if (match.matches()) {
            return new InterpretedConstraints(parseRuntimeLimit(match.group(1)));
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "The simulator could not read that request. Try: Recommend unwatched films within 120 minutes.");
    }

    @GetMapping("/api/me/recommendations/interpret")
    InterpreterMode mode() {
        return new InterpreterMode(openAi == null ? "simulation" : "openai");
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

    record RecommendationRequest(String prompt) {}

    record InterpretedConstraints(int maxRuntimeMinutes) {}

    record InterpreterMode(String mode) {}
}
