CREATE TABLE user_cinematic_dna_settings (
    user_id bigint PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    ai_enabled boolean NOT NULL DEFAULT true,
    include_notes boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT statement_timestamp()
);

CREATE TABLE cinematic_dna_cache (
    user_id bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    locale text NOT NULL CHECK (locale IN ('en', 'es-MX', 'zh-CN')),
    include_notes boolean NOT NULL DEFAULT false,
    profile_hash text NOT NULL,
    headline text NOT NULL,
    summary text NOT NULL,
    tags_json text NOT NULL DEFAULT '[]',
    period_note text,
    generated_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (user_id, locale)
);
