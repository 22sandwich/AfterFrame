package com.afterframe.backend.identity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.afterframe.backend.catalog.CatalogQueries;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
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
@RequestMapping("/api/me/friends/{friendId}/match")
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class MovieMatchController {
    private static final int CANDIDATE_POOL_SIZE = 25;
    private static final int MAX_RESULTS = 6;
    private final JdbcClient jdbc;
    private final CatalogQueries catalog;
    private final OpenAiRecommendationReranker reranker;
    private final OpenAiUsage usage;

    MovieMatchController(JdbcClient jdbc,
                         CatalogQueries catalog,
                         ObjectProvider<OpenAiRecommendationReranker> rerankerProvider,
                         OpenAiUsage usage) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.reranker = rerankerProvider.getIfAvailable();
        this.usage = usage;
    }

    @GetMapping
    ResponseEntity<ConsentStatus> status(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                         @PathVariable long friendId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loadConsentStatus(member.id(), friendId));
    }

    @PutMapping("/consent")
    @Transactional
    ResponseEntity<ConsentStatus> setConsent(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                             @PathVariable long friendId,
                                             @RequestBody ConsentInput input) {
        if (input == null || input.enabled() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Specify enabled (true or false).");
        }
        long me = member.id();
        validateFriendId(me, friendId);
        long low = Math.min(me, friendId);
        long high = Math.max(me, friendId);
        String sql = me == low
                ? """
                  UPDATE friendships SET match_consent_low = :enabled
                  WHERE user_low_id = :low AND user_high_id = :high AND status = 'ACCEPTED'
                  """
                : """
                  UPDATE friendships SET match_consent_high = :enabled
                  WHERE user_low_id = :low AND user_high_id = :high AND status = 'ACCEPTED'
                  """;
        int updated = jdbc.sql(sql)
                .param("enabled", input.enabled())
                .param("low", low)
                .param("high", high)
                .update();
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Accepted friendship not found.");
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loadConsentStatus(me, friendId));
    }

    @GetMapping("/preview")
    ResponseEntity<MatchResponse> preview(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                          @PathVariable long friendId,
                                          @RequestParam(defaultValue = "MOVIE") String mediaScope,
                                          @RequestParam(required = false) String locale) {
        long me = member.id();
        ConsentStatus consent = loadConsentStatus(me, friendId);
        if (!consent.active()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Both friends must enable Movie Match consent before running shared recommendations.");
        }
        String resolvedLocale = resolveLocale(me, locale);
        var hintsA = catalog.memberAggregateTasteHints(me);
        var hintsB = catalog.memberAggregateTasteHints(friendId);
        boolean sparseEvidence = hintsA.signalCount() < 3 || hintsB.signalCount() < 3;
        var candidates = catalog.jointMatchCandidates(me, friendId, null, null, null,
                List.of(), List.of(), List.of(), List.of(), mediaScope, MAX_RESULTS);
        if (candidates.isEmpty()) {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(new MatchResponse("empty", sparseEvidence, null, List.of(), Map.of(), null));
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(deterministicMatch(candidates, null, resolvedLocale, sparseEvidence, null, null));
    }

    @PostMapping
    ResponseEntity<MatchResponse> runMatch(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                           @PathVariable long friendId,
                                           @RequestBody(required = false) MatchRequest request) {
        long me = member.id();
        ConsentStatus consent = loadConsentStatus(me, friendId);
        if (!consent.active()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Both friends must enable Movie Match consent before running shared recommendations.");
        }

        Integer manualRuntime = request == null ? null : request.maxRuntimeMinutes();
        if (manualRuntime != null && (manualRuntime < 1 || manualRuntime > 1000)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Maximum runtime must be between 1 and 1000 minutes.");
        }
        String prompt = request == null || request.prompt() == null ? "" : request.prompt().strip();
        if (prompt.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep your shared mood prompt within 300 characters.");
        }
        String locale = resolveLocale(me, request == null ? null : request.locale());
        boolean isSpanish = "es-MX".equals(locale);
        boolean isChinese = "zh-CN".equals(locale);
        boolean aiLive = reranker != null && usage.isLiveEnabled();

        Integer effectiveRuntime = manualRuntime;
        Integer minYear = null;
        Integer maxYear = null;
        List<String> languages = List.of();
        List<String> countries = List.of();
        List<String> keywords = List.of();
        List<String> suggestedTitles = List.of();
        String replyLanguage = isChinese ? "Simplified Chinese" : isSpanish ? "Mexican Spanish" : "English";
        OpenAiRecommendationReranker.AskFilters appliedFilters = null;

        String mediaScope = request == null || request.mediaScope() == null || request.mediaScope().isBlank()
                ? "MOVIE" : request.mediaScope().strip();

        if (!prompt.isBlank() && aiLive) {
            Long parseReservation = usage.reserve(me);
            if (parseReservation != null) {
                var parsed = reranker.parseAsk(prompt, mediaScope);
                usage.finish(parseReservation, parsed.outcome(), parsed.inputTokens(), parsed.outputTokens());
                if (parsed.outcome() == OpenAiUsage.Outcome.SUCCEEDED && parsed.filters() != null) {
                    var f = parsed.filters();
                    appliedFilters = f;
                    if (f.maxRuntimeMinutes() != null) {
                        effectiveRuntime = effectiveRuntime == null
                                ? f.maxRuntimeMinutes()
                                : Math.min(effectiveRuntime, f.maxRuntimeMinutes());
                    }
                    minYear = f.minYear();
                    maxYear = f.maxYear();
                    languages = f.languages();
                    countries = f.countries();
                    keywords = f.keywords();
                    suggestedTitles = f.suggestedTitles();
                    if (f.replyLanguage() != null && !f.replyLanguage().isBlank()) {
                        replyLanguage = f.replyLanguage();
                    }
                }
            }
        }

        var hintsA = catalog.memberAggregateTasteHints(me);
        var hintsB = catalog.memberAggregateTasteHints(friendId);
        boolean sparseEvidence = hintsA.signalCount() < 3 || hintsB.signalCount() < 3;

        var candidates = catalog.jointMatchCandidates(me, friendId, effectiveRuntime, minYear, maxYear,
                languages, countries, keywords, suggestedTitles, mediaScope, CANDIDATE_POOL_SIZE);
        if (candidates.isEmpty()) {
            String emptyNotice = isChinese
                    ? "没有找到两人都未看过且同时满足所有筛选条件的电影。"
                    : isSpanish
                    ? "Ninguna película sin ver por ambos cumple con todos los filtros."
                    : "No films unwatched by both of you match all of these constraints.";
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(new MatchResponse("empty", sparseEvidence, appliedFilters, List.of(), Map.of(), emptyNotice));
        }

        if (aiLive) {
            Long rerankReservation = null;
            String quotaNotice = null;
            try {
                rerankReservation = usage.reserve(me);
            } catch (ResponseStatusException quotaOrBudget) {
                quotaNotice = quotaOrBudget.getReason();
            }
            if (rerankReservation != null) {
                var genres = catalog.candidateGenres(candidates.stream().map(CatalogQueries.FilmSummary::id).toList());
                var result = reranker.rerankForMatch(prompt.isBlank() ? null : prompt, replyLanguage,
                        hintsA, hintsB, candidates, genres, effectiveRuntime);
                usage.finish(rerankReservation, result.outcome(), result.inputTokens(), result.outputTokens());
                if (result.outcome() == OpenAiUsage.Outcome.SUCCEEDED && !result.picks().isEmpty()) {
                    Map<Long, CatalogQueries.FilmSummary> byId = candidates.stream()
                            .collect(Collectors.toMap(CatalogQueries.FilmSummary::id, Function.identity(), (a, b) -> a));
                    List<CatalogQueries.FilmSummary> items = new ArrayList<>();
                    Map<Long, String> reasons = new LinkedHashMap<>();
                    for (var pick : result.picks()) {
                        var film = byId.get(pick.movieId());
                        if (film != null && !reasons.containsKey(film.id())) {
                            items.add(film);
                            reasons.put(film.id(), pick.reason());
                        }
                    }
                    if (!items.isEmpty()) {
                        return ResponseEntity.ok()
                                .cacheControl(CacheControl.noStore())
                                .body(new MatchResponse("openai", sparseEvidence, appliedFilters, items, reasons, null));
                    }
                }
            }
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(deterministicMatch(candidates, effectiveRuntime, locale, sparseEvidence, appliedFilters, quotaNotice));
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(deterministicMatch(candidates, effectiveRuntime, locale, sparseEvidence, appliedFilters, null));
    }

    private static MatchResponse deterministicMatch(List<CatalogQueries.FilmSummary> candidates,
                                                    Integer maxRuntime,
                                                    String locale,
                                                    boolean sparseEvidence,
                                                    OpenAiRecommendationReranker.AskFilters appliedFilters,
                                                    String notice) {
        boolean isSpanish = "es-MX".equals(locale);
        boolean isChinese = "zh-CN".equals(locale);
        List<CatalogQueries.FilmSummary> top = diversifyDirectors(candidates, MAX_RESULTS);
        Map<Long, String> reasons = new LinkedHashMap<>();
        for (var film : top) {
            String reason;
            if (maxRuntime != null && film.runtimeMinutes() != null) {
                reason = isChinese
                        ? "两人都未看过，符合 " + maxRuntime + " 分钟时长限制，且兼顾双方观影口味。"
                        : isSpanish
                        ? "Sin ver por ambos, encaja en tu límite de " + maxRuntime + " min y equilibra sus gustos."
                        : "Unwatched by both of you, fits your " + maxRuntime + "-minute limit, and balances both profiles.";
            } else {
                reason = isChinese
                        ? "两人都未看过，综合双方观影偏好均衡挑选。"
                        : isSpanish
                        ? "Sin ver por ambos y seleccionada para equilibrar los gustos de las dos personas."
                        : "Unwatched by both of you and ranked to balance both taste profiles.";
            }
            reasons.put(film.id(), reason);
        }
        return new MatchResponse("deterministic", sparseEvidence, appliedFilters, top, reasons, notice);
    }

    private static List<CatalogQueries.FilmSummary> diversifyDirectors(List<CatalogQueries.FilmSummary> candidates, int limit) {
        List<CatalogQueries.FilmSummary> picked = new ArrayList<>();
        List<CatalogQueries.FilmSummary> deferred = new ArrayList<>();
        java.util.Set<Long> seenDirectors = new java.util.HashSet<>();
        for (var film : candidates) {
            if (picked.size() >= limit) break;
            Long primaryDirector = film.directors().isEmpty() ? null : film.directors().get(0).id();
            if (primaryDirector == null || seenDirectors.add(primaryDirector)) {
                picked.add(film);
            } else {
                deferred.add(film);
            }
        }
        for (var film : deferred) {
            if (picked.size() >= limit) break;
            picked.add(film);
        }
        return picked;
    }

    private ConsentStatus loadConsentStatus(long me, long friendId) {
        validateFriendId(me, friendId);
        long low = Math.min(me, friendId);
        long high = Math.max(me, friendId);
        var row = jdbc.sql("""
                SELECT u.id,
                       u.display_name,
                       u.avatar_png IS NOT NULL AS has_avatar,
                       f.match_consent_low,
                       f.match_consent_high
                FROM friendships f
                JOIN users u ON u.id = :friendId
                WHERE f.user_low_id = :low
                  AND f.user_high_id = :high
                  AND f.status = 'ACCEPTED'
                  AND u.status = 'ACTIVE'
                """)
                .param("friendId", friendId)
                .param("low", low)
                .param("high", high)
                .query((rs, index) -> {
                    boolean lowConsent = rs.getBoolean("match_consent_low");
                    boolean highConsent = rs.getBoolean("match_consent_high");
                    boolean myConsent = me == low ? lowConsent : highConsent;
                    boolean friendConsent = me == low ? highConsent : lowConsent;
                    String displayName = rs.getString("display_name");
                    String safeName = (displayName == null || displayName.isBlank()) ? "Member #" + friendId : displayName;
                    return new ConsentStatus(
                            friendId,
                            safeName,
                            rs.getBoolean("has_avatar"),
                            myConsent,
                            friendConsent,
                            myConsent && friendConsent,
                            reranker != null && usage.isLiveEnabled());
                })
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Accepted friendship not found."));
        return row;
    }

    private String resolveLocale(long owner, String requested) {
        if (requested != null && !requested.isBlank()) {
            return MemberProfile.normalizeLocale(requested);
        }
        return jdbc.sql("SELECT preferred_locale FROM users WHERE id = :owner")
                .param("owner", owner)
                .query(String.class)
                .optional()
                .orElse("en");
    }

    private static void validateFriendId(long me, long friendId) {
        if (friendId <= 0 || friendId == me) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid friend ID.");
        }
    }

    record ConsentInput(Boolean enabled) {}

    record ConsentStatus(long friendId, String friendName, boolean friendHasAvatar,
                         boolean myConsent, boolean friendConsent, boolean active, boolean aiEnabled) {}

    record MatchRequest(Integer maxRuntimeMinutes, String prompt, String locale, String mediaScope) {}

    record MatchResponse(String mode, boolean sparseEvidence,
                         OpenAiRecommendationReranker.AskFilters filters,
                         List<CatalogQueries.FilmSummary> items,
                         Map<Long, String> reasons,
                         String notice) {}
}
