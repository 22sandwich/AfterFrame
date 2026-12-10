package com.afterframe.backend.identity;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.afterframe.backend.catalog.CatalogQueries;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
class AiRecommendationCurator {
    private static final int CANDIDATE_POOL_SIZE = 25;
    private static final int REFRESH_POOL_SIZE = 50;
    private static final int ASK_CANDIDATE_POOL_SIZE = 30;
    private static final int TASTE_PROFILE_LIMIT = 15;
    private final CatalogQueries catalog;
    private final JdbcClient jdbc;
    private final OpenAiRecommendationReranker reranker;
    private final OpenAiUsage usage;
    private final JsonMapper json;

    AiRecommendationCurator(CatalogQueries catalog,
                            JdbcClient jdbc,
                            ObjectProvider<OpenAiRecommendationReranker> rerankerProvider,
                            OpenAiUsage usage,
                            JsonMapper json) {
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.reranker = rerankerProvider.getIfAvailable();
        this.usage = usage;
        this.json = json;
    }

    CuratedResponse curated(long owner, Integer maxRuntimeMinutes, String requestedLocale, boolean forceRefresh) {
        return curated(owner, maxRuntimeMinutes, requestedLocale, "MOVIE", forceRefresh);
    }

    CuratedResponse curated(long owner, Integer maxRuntimeMinutes, String requestedLocale,
                            String mediaScope, boolean forceRefresh) {
        if (reranker == null || !usage.isLiveEnabled()) {
            return CuratedResponse.unavailable();
        }
        String scope = (mediaScope == null || mediaScope.isBlank()) ? "MOVIE" : mediaScope.strip().toUpperCase(Locale.ROOT);
        String locale = resolveLocale(owner, requestedLocale);
        boolean isSpanish = "es-MX".equals(locale);
        boolean isChinese = "zh-CN".equals(locale);
        var taste = catalog.memberTasteProfile(owner, scope, TASTE_PROFILE_LIMIT);
        if (taste.isEmpty()) {
            return new CuratedResponse("cold_start", false, List.of(), Map.of(), null,
                    isChinese
                            ? "先收藏几部想看的电影或为看过的电影评分，即可开启 AI 精选推荐。"
                            : isSpanish
                            ? "Agrega películas a tu lista por ver o califica algunas películas para activar la selección de IA."
                            : "Add films to your watchlist or rate a few films to unlock AI-curated picks.");
        }
        var candidatePage = catalog.recommendationCandidates(owner, maxRuntimeMinutes, List.of(), scope, 0, REFRESH_POOL_SIZE);
        var allCandidates = candidatePage.items();
        if (allCandidates.isEmpty()) {
            return new CuratedResponse("empty", false, List.of(), Map.of(), null, null);
        }
        Map<Long, CatalogQueries.FilmSummary> byId = allCandidates.stream()
                .collect(Collectors.toMap(CatalogQueries.FilmSummary::id, Function.identity(), (a, b) -> a));
        int runtimeKey = cacheRuntimeKey(scope, maxRuntimeMinutes);
        String fingerprint = catalog.memberTasteFingerprint(owner) + "|" + scope;

        Optional<CachedEntry> cached = readCache(owner, runtimeKey, locale, fingerprint);
        if (!forceRefresh && cached.isPresent()) {
            var resolved = resolvePicks(cached.get().picks(), byId);
            if (!resolved.items().isEmpty()) {
                return new CuratedResponse("openai", true, resolved.items(), resolved.reasons(),
                        cached.get().generatedAt(), null);
            }
        }

        List<CatalogQueries.FilmSummary> candidates = selectCandidatePool(allCandidates, forceRefresh, cached);

        Long reservation;
        try {
            reservation = usage.reserve(owner);
        } catch (ResponseStatusException quotaOrBudget) {
            return new CuratedResponse("fallback", false, List.of(), Map.of(), null,
                    quotaOrBudget.getReason());
        }
        if (reservation == null) {
            return CuratedResponse.unavailable();
        }

        var genres = catalog.candidateGenres(candidates.stream().map(CatalogQueries.FilmSummary::id).toList());
        String targetLanguage = isChinese ? "Simplified Chinese" : isSpanish ? "Mexican Spanish" : "English";
        var result = reranker.rerank(targetLanguage, taste, candidates, genres, maxRuntimeMinutes);
        usage.finish(reservation, result.outcome(), result.inputTokens(), result.outputTokens());

        if (result.outcome() != OpenAiUsage.Outcome.SUCCEEDED || result.picks().isEmpty()) {
            return new CuratedResponse("fallback", false, List.of(), Map.of(), null,
                    isChinese
                            ? "暂时无法生成 AI 精选推荐，以下为你展示标准推荐。"
                            : isSpanish
                            ? "No se pudo generar la selección de IA en este momento. Mostrando recomendaciones estándar abajo."
                            : "AI curation could not be generated right now. Showing standard recommendations below.");
        }

        OffsetDateTime generatedAt = writeCache(owner, runtimeKey, locale, fingerprint, result.picks());
        var resolved = resolvePicks(result.picks(), byId);
        return new CuratedResponse("openai", false, resolved.items(), resolved.reasons(), generatedAt, null);
    }

    private static int cacheRuntimeKey(String scope, Integer maxRuntimeMinutes) {
        return switch (scope) {
            case "TV_SERIES" -> 1_000_001;
            case "ANIME" -> 1_000_002;
            case "DOCUMENTARY" -> 1_000_003;
            default -> maxRuntimeMinutes == null ? 0 : maxRuntimeMinutes;
        };
    }

    private static List<CatalogQueries.FilmSummary> selectCandidatePool(List<CatalogQueries.FilmSummary> allCandidates,
                                                                        boolean forceRefresh,
                                                                        Optional<CachedEntry> cached) {
        if (!forceRefresh) {
            return allCandidates.stream().limit(CANDIDATE_POOL_SIZE).toList();
        }
        Set<Long> previousIds = cached.map(entry -> entry.picks().stream()
                        .map(OpenAiRecommendationReranker.Pick::movieId)
                        .collect(Collectors.toSet()))
                .orElse(Set.of());
        List<CatalogQueries.FilmSummary> fresh = allCandidates.stream()
                .filter(film -> !previousIds.contains(film.id()))
                .collect(Collectors.toCollection(ArrayList::new));
        if (fresh.size() < 6) {
            return allCandidates.stream().limit(CANDIDATE_POOL_SIZE).toList();
        }
        Collections.shuffle(fresh);
        return fresh.stream().limit(CANDIDATE_POOL_SIZE).toList();
    }

    AskResponse ask(long owner, String prompt) {
        return ask(owner, prompt, "MOVIE");
    }

    AskResponse ask(long owner, String prompt, String mediaScope) {
        if (reranker == null || !usage.isLiveEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Live AI search is not enabled in this environment.");
        }
        String scope = (mediaScope == null || mediaScope.isBlank()) ? "MOVIE" : mediaScope.strip().toUpperCase(Locale.ROOT);
        Long parseReservation = usage.reserve(owner);
        if (parseReservation == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Live AI search is currently disabled.");
        }
        var parsed = reranker.parseAsk(prompt, scope);
        usage.finish(parseReservation, parsed.outcome(), parsed.inputTokens(), parsed.outputTokens());
        if (parsed.outcome() != OpenAiUsage.Outcome.SUCCEEDED || parsed.filters() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "The model could not read that request. Please try again.");
        }
        var filters = parsed.filters();
        var candidates = catalog.askCandidates(owner, filters.maxRuntimeMinutes(), filters.minYear(),
                filters.maxYear(), filters.languages(), filters.countries(), filters.keywords(),
                filters.suggestedTitles(), scope, ASK_CANDIDATE_POOL_SIZE);
        if (candidates.isEmpty()) {
            return new AskResponse(filters, List.of(), Map.of(),
                    "No unwatched films in the catalog match all of your constraints.");
        }

        Long rerankReservation;
        try {
            rerankReservation = usage.reserve(owner);
        } catch (ResponseStatusException quotaOrBudget) {
            return new AskResponse(filters, candidates.stream().limit(6).toList(), Map.of(),
                    quotaOrBudget.getReason());
        }
        if (rerankReservation == null) {
            return new AskResponse(filters, candidates.stream().limit(6).toList(), Map.of(), null);
        }

        var taste = catalog.memberTasteProfile(owner, scope, 10);
        var genres = catalog.candidateGenres(candidates.stream().map(CatalogQueries.FilmSummary::id).toList());
        var result = reranker.rerankForPrompt(prompt, filters.replyLanguage(), taste, candidates, genres,
                filters.maxRuntimeMinutes());
        usage.finish(rerankReservation, result.outcome(), result.inputTokens(), result.outputTokens());

        if (result.outcome() == OpenAiUsage.Outcome.SUCCEEDED && result.picks().isEmpty()) {
            return new AskResponse(filters, List.of(), Map.of(),
                    "No unwatched films in the catalog closely match your request.");
        }
        if (result.outcome() != OpenAiUsage.Outcome.SUCCEEDED) {
            return new AskResponse(filters, candidates.stream().limit(6).toList(), Map.of(),
                    "Showing catalog matches for your filters.");
        }
        Map<Long, CatalogQueries.FilmSummary> byId = candidates.stream()
                .collect(Collectors.toMap(CatalogQueries.FilmSummary::id, Function.identity(), (a, b) -> a));
        var resolved = resolvePicks(result.picks(), byId);
        return new AskResponse(filters, resolved.items(), resolved.reasons(), null);
    }

    private String resolveLocale(long owner, String requestedLocale) {
        if (requestedLocale != null) {
            return requestedLocale;
        }
        return jdbc.sql("SELECT preferred_locale FROM users WHERE id = :owner")
                .param("owner", owner)
                .query(String.class)
                .optional()
                .orElse("en");
    }

    private Optional<CachedEntry> readCache(long owner, int runtimeKey, String locale, String fingerprint) {
        return jdbc.sql("""
                SELECT picks_json::text AS picks_json, generated_at
                FROM user_ai_recommendation_cache
                WHERE user_id = :owner AND max_runtime_minutes = :runtime AND locale = :locale
                  AND taste_fingerprint = :fingerprint
                """)
                .param("owner", owner)
                .param("runtime", runtimeKey)
                .param("locale", locale)
                .param("fingerprint", fingerprint)
                .query((row, index) -> new CachedEntry(
                        parseCachedPicks(row.getString("picks_json")),
                        row.getObject("generated_at", OffsetDateTime.class)))
                .optional();
    }

    private OffsetDateTime writeCache(long owner, int runtimeKey, String locale, String fingerprint,
                                      List<OpenAiRecommendationReranker.Pick> picks) {
        String picksJson = json.writeValueAsString(picks);
        return jdbc.sql("""
                INSERT INTO user_ai_recommendation_cache
                    (user_id, max_runtime_minutes, locale, taste_fingerprint, picks_json, model, generated_at)
                VALUES (:owner, :runtime, :locale, :fingerprint, CAST(:picks AS jsonb), :model, statement_timestamp())
                ON CONFLICT (user_id, max_runtime_minutes, locale) DO UPDATE SET
                    taste_fingerprint = EXCLUDED.taste_fingerprint,
                    picks_json = EXCLUDED.picks_json,
                    model = EXCLUDED.model,
                    generated_at = statement_timestamp()
                RETURNING generated_at
                """)
                .param("owner", owner)
                .param("runtime", runtimeKey)
                .param("locale", locale)
                .param("fingerprint", fingerprint)
                .param("picks", picksJson)
                .param("model", OpenAiUsage.MODEL)
                .query(OffsetDateTime.class)
                .single();
    }

    private List<OpenAiRecommendationReranker.Pick> parseCachedPicks(String raw) {
        try {
            JsonNode array = json.readTree(raw);
            if (!array.isArray()) return List.of();
            List<OpenAiRecommendationReranker.Pick> picks = new ArrayList<>();
            for (JsonNode item : array) {
                if (item.has("movieId") && item.has("reason")
                        && item.get("movieId").canConvertToLong() && item.get("reason").isString()) {
                    picks.add(new OpenAiRecommendationReranker.Pick(
                            item.get("movieId").longValue(), item.get("reason").stringValue()));
                }
            }
            return picks;
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private static Resolved resolvePicks(List<OpenAiRecommendationReranker.Pick> picks,
                                         Map<Long, CatalogQueries.FilmSummary> byId) {
        List<CatalogQueries.FilmSummary> items = new ArrayList<>();
        Map<Long, String> reasons = new LinkedHashMap<>();
        for (var pick : picks) {
            CatalogQueries.FilmSummary film = byId.get(pick.movieId());
            if (film != null && !reasons.containsKey(film.id())) {
                items.add(film);
                reasons.put(film.id(), pick.reason());
            }
        }
        return new Resolved(items, reasons);
    }

    private record CachedEntry(List<OpenAiRecommendationReranker.Pick> picks, OffsetDateTime generatedAt) {}
    private record Resolved(List<CatalogQueries.FilmSummary> items, Map<Long, String> reasons) {}

    record CuratedResponse(String mode, boolean cached, List<CatalogQueries.FilmSummary> items,
                           Map<Long, String> reasons, OffsetDateTime generatedAt, String notice) {
        static CuratedResponse unavailable() {
            return new CuratedResponse("unavailable", false, List.of(), Map.of(), null, null);
        }
    }

    record AskResponse(OpenAiRecommendationReranker.AskFilters filters,
                       List<CatalogQueries.FilmSummary> items,
                       Map<Long, String> reasons,
                       String notice) {}
}
