-- Optional opt-in sharing of film star ratings with accepted friends (default off).
-- Private notes are never shared under any setting.
ALTER TABLE users
    ADD COLUMN ratings_share_visible boolean NOT NULL DEFAULT false;
