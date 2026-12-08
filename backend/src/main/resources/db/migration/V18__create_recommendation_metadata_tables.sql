CREATE TABLE movie_features (
    movie_id bigint NOT NULL REFERENCES movies (id) ON DELETE CASCADE,
    feature_type text NOT NULL CHECK (feature_type IN ('GENRE', 'COUNTRY', 'LANGUAGE', 'WRITER', 'CAST')),
    wikidata_qid text NOT NULL CHECK (wikidata_qid ~ '^Q[1-9][0-9]*$'),
    label text NOT NULL CHECK (btrim(label) <> ''),
    PRIMARY KEY (movie_id, feature_type, wikidata_qid)
);

CREATE INDEX movie_features_type_qid_idx
    ON movie_features (feature_type, wikidata_qid, movie_id);

CREATE TABLE movie_imdb_ratings (
    movie_id bigint PRIMARY KEY REFERENCES movies (id) ON DELETE CASCADE,
    imdb_id text NOT NULL CHECK (imdb_id ~ '^tt[0-9]+$'),
    average_rating numeric(3, 1) NOT NULL CHECK (average_rating >= 0.0 AND average_rating <= 10.0),
    num_votes integer NOT NULL CHECK (num_votes >= 0),
    imported_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
