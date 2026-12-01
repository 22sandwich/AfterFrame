CREATE TABLE movies (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    wikidata_qid text UNIQUE CHECK (wikidata_qid ~ '^Q[1-9][0-9]*$'),
    title text NOT NULL CHECK (btrim(title) <> ''),
    original_title text CHECK (btrim(original_title) <> ''),
    year integer CHECK (year > 0),
    runtime_minutes integer CHECK (runtime_minutes > 0)
);

CREATE TABLE directors (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    wikidata_qid text UNIQUE CHECK (wikidata_qid ~ '^Q[1-9][0-9]*$'),
    display_name text NOT NULL CHECK (btrim(display_name) <> '')
);

CREATE TABLE movie_directors (
    movie_id bigint NOT NULL REFERENCES movies (id) ON DELETE CASCADE,
    director_id bigint NOT NULL REFERENCES directors (id) ON DELETE CASCADE,
    PRIMARY KEY (movie_id, director_id)
);

CREATE INDEX movie_directors_director_movie_idx
    ON movie_directors (director_id, movie_id);

CREATE TABLE movie_external_ids (
    movie_id bigint NOT NULL REFERENCES movies (id) ON DELETE CASCADE,
    provider text NOT NULL CHECK (btrim(provider) <> ''),
    external_id text NOT NULL CHECK (btrim(external_id) <> ''),
    PRIMARY KEY (provider, external_id)
);

CREATE INDEX movie_external_ids_movie_idx ON movie_external_ids (movie_id);
