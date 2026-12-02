CREATE TABLE movie_ratings (
    user_id bigint NOT NULL REFERENCES users (id),
    movie_id bigint NOT NULL REFERENCES movies (id),
    half_stars smallint NOT NULL CHECK (half_stars BETWEEN 1 AND 10),
    PRIMARY KEY (user_id, movie_id)
);

CREATE TABLE reviews (
    user_id bigint NOT NULL REFERENCES users (id),
    movie_id bigint NOT NULL REFERENCES movies (id),
    body text NOT NULL CHECK (char_length(body) BETWEEN 1 AND 10000),
    PRIMARY KEY (user_id, movie_id)
);
