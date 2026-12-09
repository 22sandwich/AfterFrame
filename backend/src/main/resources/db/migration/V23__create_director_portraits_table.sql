-- Stores verified TMDB portrait paths matched to catalog directors.
-- Only stores metadata references (no mirrored image bytes); frontend loads from image.tmdb.org.
CREATE TABLE director_portraits (
    director_id bigint PRIMARY KEY REFERENCES directors(id) ON DELETE CASCADE,
    provider text NOT NULL DEFAULT 'tmdb' CHECK (provider = 'tmdb'),
    tmdb_person_id bigint NOT NULL CHECK (tmdb_person_id > 0),
    profile_path text NOT NULL CHECK (profile_path ~ '^/[A-Za-z0-9._-]+$'),
    retrieved_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
