-- Expand supported UI locales to include Simplified Chinese (zh-CN).
ALTER TABLE users
    DROP CONSTRAINT users_preferred_locale_check,
    ADD CONSTRAINT users_preferred_locale_check
        CHECK (preferred_locale IN ('en', 'es-MX', 'zh-CN'));

ALTER TABLE user_ai_recommendation_cache
    DROP CONSTRAINT user_ai_recommendation_cache_locale_check,
    ADD CONSTRAINT user_ai_recommendation_cache_locale_check
        CHECK (locale IN ('en', 'es-MX', 'zh-CN'));
