CREATE TABLE user_movies (
    user_id bigint NOT NULL REFERENCES users (id),
    movie_id bigint NOT NULL REFERENCES movies (id),
    status text NOT NULL CHECK (status IN ('WATCHED', 'WATCHLIST')),
    watched_on date CHECK (status = 'WATCHED' OR watched_on IS NULL),
    updated_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (user_id, movie_id)
);

CREATE INDEX user_movies_recent_idx ON user_movies (user_id, updated_at DESC, movie_id DESC);
