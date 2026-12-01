CREATE TABLE movie_title_variants (
    movie_id bigint NOT NULL REFERENCES movies (id) ON DELETE CASCADE,
    language_tag text NOT NULL CHECK (btrim(language_tag) <> ''),
    title text NOT NULL CHECK (btrim(title) <> ''),
    PRIMARY KEY (movie_id, language_tag, title)
);

CREATE TABLE wikidata_catalog_sources (
    qid text PRIMARY KEY CHECK (qid ~ '^Q[1-9][0-9]*$'),
    source text NOT NULL DEFAULT 'Wikidata',
    canonical_url text GENERATED ALWAYS AS ('https://www.wikidata.org/wiki/' || qid) STORED,
    rights_holder text NOT NULL DEFAULT 'Wikidata contributors',
    license text NOT NULL DEFAULT 'CC0-1.0',
    license_url text NOT NULL DEFAULT 'https://creativecommons.org/publicdomain/zero/1.0/',
    review_state text NOT NULL DEFAULT 'VERIFIED_STRUCTURED_DATA',
    retrieved_at timestamptz NOT NULL
);
