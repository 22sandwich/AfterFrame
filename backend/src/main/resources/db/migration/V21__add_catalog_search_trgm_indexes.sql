-- Enable pg_trgm for fast substring search at 30k-50k+ catalog scale.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX movies_title_trgm_idx
    ON movies USING gin (lower(title) gin_trgm_ops);

CREATE INDEX movies_original_title_trgm_idx
    ON movies USING gin (lower(original_title) gin_trgm_ops)
    WHERE original_title IS NOT NULL;

CREATE INDEX movie_title_variants_title_trgm_idx
    ON movie_title_variants USING gin (lower(title) gin_trgm_ops);

-- Support fast index-ordered catalog browsing (ORDER BY year DESC NULLS LAST, id).
CREATE INDEX movies_browse_year_id_idx
    ON movies (year DESC NULLS LAST, id ASC);
