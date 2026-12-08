-- Per-user cache for AI-curated recommendation picks and explanations.
-- Keyed by (user_id, max_runtime_minutes) where 0 represents no runtime limit.
CREATE TABLE user_ai_recommendation_cache (
    user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    max_runtime_minutes integer NOT NULL DEFAULT 0 CHECK (max_runtime_minutes >= 0),
    taste_fingerprint text NOT NULL,
    picks_json jsonb NOT NULL,
    model text NOT NULL,
    generated_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (user_id, max_runtime_minutes)
);
