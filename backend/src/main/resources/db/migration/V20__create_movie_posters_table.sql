-- Stores verified TMDB poster paths matched to catalog films.
-- Only stores metadata references (no mirrored image bytes); frontend loads from image.tmdb.org.
CREATE TABLE movie_posters (
    movie_id bigint PRIMARY KEY REFERENCES movies(id) ON DELETE CASCADE,
    provider text NOT NULL DEFAULT 'tmdb' CHECK (provider = 'tmdb'),
    tmdb_id bigint NOT NULL CHECK (tmdb_id > 0),
    poster_path text NOT NULL CHECK (poster_path ~ '^/[A-Za-z0-9._-]+$'),
    retrieved_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
