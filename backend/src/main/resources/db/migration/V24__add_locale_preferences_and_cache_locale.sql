-- Per-user UI locale preference (AF2-01) and locale-isolated AI curated recommendation cache (AF2-02).
ALTER TABLE users
    ADD COLUMN preferred_locale text NOT NULL DEFAULT 'en'
        CHECK (preferred_locale IN ('en', 'es-MX'));

ALTER TABLE user_ai_recommendation_cache
    ADD COLUMN locale text NOT NULL DEFAULT 'en'
        CHECK (locale IN ('en', 'es-MX'));

ALTER TABLE user_ai_recommendation_cache
    DROP CONSTRAINT user_ai_recommendation_cache_pkey,
    ADD PRIMARY KEY (user_id, max_runtime_minutes, locale);
