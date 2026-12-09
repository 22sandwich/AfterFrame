package com.afterframe.backend.identity;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("local-db & !wikidata-import & !bootstrap-admin")
class OpenAiUsage {
    static final String MODEL = "gpt-6-luna";
    static final int MAX_COMPLETION_TOKENS = 128;
    // Standard uncached USD rates per token, expressed in billionths of one dollar.
    static final String RATE_VERSION = "luna-standard-2026-12-08";
    static final long INPUT_RATE = 100;
    static final long OUTPUT_RATE = 500;
    // Covers the bounded prompt, fixed instructions, and schema overhead for this interpreter.
    static final long REQUEST_RESERVE = 8192 * INPUT_RATE + MAX_COMPLETION_TOKENS * OUTPUT_RATE;
    private static final long CENT_IN_NANO_USD = 10_000_000;
    private final JdbcClient jdbc;
    private final OpenAiRequestQuota quota;
    private final AdminAudit audit;
    private final AdminConfirmations confirmations;
    private final boolean policyWritesEnabled;
    private final boolean providerConfigured;

    OpenAiUsage(JdbcClient jdbc, OpenAiRequestQuota quota, AdminAudit audit, AdminConfirmations confirmations,
            ObjectProvider<OpenAiRecommendationInterpreter> provider,
            @Value("${afterframe.ai.policy.writes.enabled:false}") boolean policyWritesEnabled) {
        this.jdbc = jdbc;
        this.quota = quota;
        this.audit = audit;
        this.confirmations = confirmations;
        this.policyWritesEnabled = policyWritesEnabled;
        this.providerConfigured = provider.getIfAvailable() != null;
    }

    boolean isLiveEnabled() {
        return readPolicy(false).liveEnabled();
    }

    @Transactional
    public Long reserve(long memberId) {
        Policy policy = readPolicy(true);
        if (!policy.liveEnabled()) return null;
        OffsetDateTime startedAt = jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
        var day = startedAt.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate();
        var month = day.withDayOfMonth(1);
        if (policy.monthlyBudgetCents() > 0) {
            long committed = jdbc.sql("""
                    SELECT coalesce(sum(coalesce(estimated_nano_usd, reserved_nano_usd)), 0)
                    FROM ai_request_ledger WHERE budget_month = :month
                    """).param("month", month).query(Long.class).single();
            if (committed > policy.monthlyBudgetCents() * CENT_IN_NANO_USD - REQUEST_RESERVE) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "The site's monthly model budget is currently exhausted. You can still use the manual runtime filter.");
            }
        }
        Integer userLimit = jdbc.sql("SELECT ai_daily_limit FROM users WHERE id = :id")
                .param("id", memberId).query(Integer.class).optional().orElse(null);
        int effectiveLimit = userLimit != null ? userLimit
                : (policy.dailyLimit() == null ? quota.defaultDailyLimit() : policy.dailyLimit());
        quota.reserve(memberId, effectiveLimit, day);
        return jdbc.sql("""
                INSERT INTO ai_request_ledger (started_at, budget_month, model, rate_version, reserved_nano_usd)
                VALUES (:startedAt, :month, :model, :rates, :reserve) RETURNING id
                """).param("startedAt", startedAt).param("month", month).param("model", MODEL).param("rates", RATE_VERSION)
                .param("reserve", REQUEST_RESERVE).query(Long.class).single();
    }

    @Transactional
    public void finish(long id, OpenAiRecommendationInterpreter.Result result) {
        finish(id, result.outcome(), result.inputTokens(), result.outputTokens());
    }

    @Transactional
    public void finish(long id, Outcome outcome, Integer input, Integer output) {
        // Use the same policy row lock as reservations so budget changes are serialized.
        readPolicy(true);
        Long estimate = input == null || output == null ? null : input * INPUT_RATE + output * OUTPUT_RATE;
        jdbc.sql("""
                UPDATE ai_request_ledger SET outcome = :outcome, input_tokens = :input,
                    output_tokens = :output, estimated_nano_usd = :estimate
                WHERE id = :id AND outcome = 'PENDING'
                """).param("outcome", outcome.name()).param("input", input).param("output", output)
                .param("estimate", estimate).param("id", id).update();
    }

    Summary summary() {
        var totals = jdbc.sql("""
                SELECT count(*) FILTER (WHERE started_at >= date_trunc('day', statement_timestamp(), 'UTC')) AS today,
                    count(*) AS requests,
                    count(*) FILTER (WHERE outcome = 'SUCCEEDED') AS succeeded,
                    count(*) FILTER (WHERE outcome = 'UNSUPPORTED') AS unsupported,
                    count(*) FILTER (WHERE outcome = 'PROVIDER_REJECTED') AS provider_rejected,
                    count(*) FILTER (WHERE outcome IN ('PROVIDER_ERROR', 'INVALID_REPLY')) AS errors,
                    count(*) FILTER (WHERE outcome = 'TIMEOUT') AS timed_out,
                    count(*) FILTER (WHERE outcome = 'PENDING' AND started_at > statement_timestamp() - interval '2 minutes') AS pending,
                    count(*) FILTER (WHERE estimated_nano_usd IS NULL) AS unknown_usage,
                    coalesce(sum(input_tokens), 0) AS known_input_tokens,
                    coalesce(sum(output_tokens), 0) AS known_output_tokens,
                    coalesce(sum(estimated_nano_usd), 0) AS estimated_nano_usd,
                    coalesce(sum(reserved_nano_usd) FILTER (WHERE estimated_nano_usd IS NULL), 0) AS reserved_nano_usd
                FROM ai_request_ledger
                WHERE budget_month = date_trunc('month', statement_timestamp() AT TIME ZONE 'UTC')::date
                """).query(Totals.class).single();
        return new Summary(providerConfigured, policyWritesEnabled, MODEL, RATE_VERSION, quota.defaultDailyLimit(),
                readPolicy(false), totals);
    }

    @Transactional
    public Policy change(long actor, String session, Change input) {
        if (!policyWritesEnabled) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "AI policy changes are disabled in this environment.");
        if (input.revision() == null || input.revision() < 0 || input.liveEnabled() == null
                || input.monthlyBudgetCents() == null || input.monthlyBudgetCents() < 0 || input.monthlyBudgetCents() > 1000000
                || (input.dailyLimit() != null && (input.dailyLimit() < 0 || input.dailyLimit() > 10000))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid daily quota and monthly USD budget.");
        }
        confirmations.consume(actor, session, AdminAction.CHANGE_AI_POLICY, 1, input.token());
        var policy = jdbc.sql("""
                UPDATE ai_application_policy SET revision = revision + 1, live_enabled = :live,
                    daily_limit = :daily, monthly_budget_cents = :budget
                WHERE id = 1 AND revision = :revision RETURNING revision, live_enabled, daily_limit, monthly_budget_cents
                """).param("live", input.liveEnabled()).param("daily", input.dailyLimit())
                .param("budget", input.monthlyBudgetCents()).param("revision", input.revision()).query(Policy.class)
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Reload the changed policy and review it again."));
        audit.record(actor, AdminAction.CHANGE_AI_POLICY, 1, AdminAudit.Result.SUCCEEDED, UUID.randomUUID());
        return policy;
    }

    private Policy readPolicy(boolean lock) {
        return jdbc.sql("""
                SELECT revision, live_enabled, daily_limit, monthly_budget_cents FROM ai_application_policy WHERE id = 1
                """ + (lock ? " FOR UPDATE" : "")).query(Policy.class).single();
    }

    enum Outcome { SUCCEEDED, UNSUPPORTED, INVALID_REPLY, PROVIDER_ERROR, PROVIDER_REJECTED, TIMEOUT }
    record Policy(long revision, boolean liveEnabled, Integer dailyLimit, long monthlyBudgetCents) {}
    record Change(Long revision, Boolean liveEnabled, Integer dailyLimit, Long monthlyBudgetCents, String token) {}
    record Totals(long today, long requests, long succeeded, long unsupported, long providerRejected, long errors,
                  long timedOut, long pending, long unknownUsage, long knownInputTokens, long knownOutputTokens,
                  long estimatedNanoUsd, long reservedNanoUsd) {}
    record Summary(boolean providerConfigured, boolean policyWritesEnabled, String model, String rateVersion,
                   int defaultDailyLimit, Policy policy, Totals totals) {}
}
