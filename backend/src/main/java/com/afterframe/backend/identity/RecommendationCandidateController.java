package com.afterframe.backend.identity;

import java.util.ArrayList;
import java.util.List;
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
    private final OpenAiUsage usage;
    private final AiRecommendationCurator curator;

    RecommendationCandidateController(CatalogQueries catalog, ObjectProvider<OpenAiRecommendationInterpreter> mode,
                                      OpenAiUsage usage, ObjectProvider<AiRecommendationCurator> curator) {
        this.catalog = catalog;
        this.openAi = mode.getIfAvailable();
        this.usage = usage;
        this.curator = curator.getIfAvailable();
    }

    @GetMapping("/api/me/recommendations/candidates")
    CatalogQueries.RecommendationPage candidates(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                       @RequestParam(required = false) String maxRuntimeMinutes,
                                       @RequestParam(required = false) String exclude,
                                       @RequestParam(defaultValue = "MOVIE") String mediaScope,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "25") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Page must be zero or greater. Size must be between 1 and 100.");
        }
        return catalog.recommendationCandidates(member.id(), parseRuntimeLimit(maxRuntimeMinutes),
                parseExcludeIds(exclude), mediaScope, page, size);
    }

    private static List<Long> parseExcludeIds(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        String[] parts = raw.split(",");
        if (parts.length > 20) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many excluded film IDs.");
        }
        List<Long> ids = new ArrayList<>(parts.length);
        for (String part : parts) {
            String trimmed = part.strip();
            if (trimmed.isEmpty()) continue;
            try {
                long id = Long.parseLong(trimmed);
                if (id < 1) throw new NumberFormatException();
                ids.add(id);
            } catch (NumberFormatException invalid) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Excluded film IDs must be positive integers.");
            }
        }
        return ids;
    }

    @GetMapping("/api/me/recommendations/curated")
    AiRecommendationCurator.CuratedResponse curated(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                                    @RequestParam(required = false) String maxRuntimeMinutes,
                                                    @RequestParam(required = false) String locale,
                                                    @RequestParam(defaultValue = "MOVIE") String mediaScope) {
        String normalizedLocale = parseOptionalLocale(locale);
        if (curator == null) {
            return AiRecommendationCurator.CuratedResponse.unavailable();
        }
        return curator.curated(member.id(), parseRuntimeLimit(maxRuntimeMinutes), normalizedLocale, mediaScope, false);
    }

    @PostMapping("/api/me/recommendations/curated/refresh")
    AiRecommendationCurator.CuratedResponse refreshCurated(
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
            @RequestParam(required = false) String maxRuntimeMinutes,
            @RequestParam(required = false) String locale,
            @RequestParam(defaultValue = "MOVIE") String mediaScope) {
        String normalizedLocale = parseOptionalLocale(locale);
        if (curator == null) {
            return AiRecommendationCurator.CuratedResponse.unavailable();
        }
        return curator.curated(member.id(), parseRuntimeLimit(maxRuntimeMinutes), normalizedLocale, mediaScope, true);
    }

    @PostMapping("/api/me/recommendations/ask")
    AiRecommendationCurator.AskResponse ask(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                            @RequestBody RecommendationRequest request) {
        String prompt = request.prompt();
        if (prompt == null || prompt.isBlank() || prompt.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a request of 1 to 300 characters.");
        }
        if (curator == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Live AI search is not enabled in this environment.");
        }
        return curator.ask(member.id(), prompt.strip(), request.mediaScope());
    }

    @PostMapping("/api/me/recommendations/interpret")
    InterpretedConstraints interpret(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                    @RequestBody RecommendationRequest request) {
        String prompt = request.prompt();
        if (prompt == null || prompt.isBlank() || prompt.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a request of 1 to 300 characters.");
        }
        Long reservation = openAi == null ? null : usage.reserve(member.id());
        if (reservation != null) {
            var result = openAi.interpret(prompt.strip());
            usage.finish(reservation, result);
            if (result.outcome() == OpenAiUsage.Outcome.UNSUPPORTED) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Ask for unwatched films with a maximum runtime, such as within two hours.");
            }
            if (result.outcome() != OpenAiUsage.Outcome.SUCCEEDED) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "The model could not return a runtime. Try again or use the manual runtime filter.");
            }
            return new InterpretedConstraints(result.runtime());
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
        return new InterpreterMode(openAi != null && usage.isLiveEnabled() ? "openai" : "simulation");
    }

    private static String parseOptionalLocale(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return MemberProfile.normalizeLocale(value);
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

    record RecommendationRequest(String prompt, String mediaScope) {}

    record InterpretedConstraints(int maxRuntimeMinutes) {}

    record InterpreterMode(String mode) {}
}
