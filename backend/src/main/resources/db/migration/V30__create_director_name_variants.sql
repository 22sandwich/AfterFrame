-- Multilingual labels and aliases for directors (Chinese, Japanese, English, Spanish, etc.)
-- so catalog search finds the same director's films across languages.
CREATE TABLE director_name_variants (
    director_id bigint NOT NULL REFERENCES directors (id) ON DELETE CASCADE,
    language_tag text NOT NULL CHECK (btrim(language_tag) <> ''),
    name text NOT NULL CHECK (btrim(name) <> ''),
    PRIMARY KEY (director_id, language_tag, name)
);

CREATE INDEX director_name_variants_name_trgm_idx
    ON director_name_variants USING gin (lower(name) gin_trgm_ops);
