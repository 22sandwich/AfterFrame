CREATE TABLE ai_request_ledger (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    started_at timestamptz NOT NULL DEFAULT transaction_timestamp(),
    budget_month date NOT NULL,
    model text NOT NULL,
    rate_version text NOT NULL,
    reserved_nano_usd bigint NOT NULL CHECK (reserved_nano_usd >= 0),
    outcome text NOT NULL DEFAULT 'PENDING' CHECK (outcome IN
        ('PENDING', 'SUCCEEDED', 'UNSUPPORTED', 'INVALID_REPLY', 'PROVIDER_ERROR', 'PROVIDER_REJECTED', 'TIMEOUT')),
    input_tokens integer CHECK (input_tokens >= 0),
    output_tokens integer CHECK (output_tokens >= 0),
    estimated_nano_usd bigint CHECK (estimated_nano_usd >= 0),
    CHECK ((estimated_nano_usd IS NOT NULL) = (input_tokens IS NOT NULL AND output_tokens IS NOT NULL))
);

CREATE INDEX ai_request_ledger_budget_month_idx ON ai_request_ledger (budget_month);

CREATE TABLE ai_application_policy (
    id integer PRIMARY KEY CHECK (id = 1),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    live_enabled boolean NOT NULL DEFAULT true,
    daily_limit integer CHECK (daily_limit BETWEEN 0 AND 10000),
    monthly_budget_cents bigint NOT NULL DEFAULT 0 CHECK (monthly_budget_cents BETWEEN 0 AND 1000000)
);

INSERT INTO ai_application_policy (id) VALUES (1);
