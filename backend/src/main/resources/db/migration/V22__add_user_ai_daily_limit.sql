-- Optional per-user daily AI request quota override.
-- NULL = follow global site policy; 0 = unlimited; 1..10000 = custom daily limit.
ALTER TABLE users
    ADD COLUMN ai_daily_limit integer NULL
        CHECK (ai_daily_limit IS NULL OR (ai_daily_limit >= 0 AND ai_daily_limit <= 10000));
