-- Trigram GIN index on directors.display_name so catalog search matches directors fast at 50k+ film scale.
CREATE INDEX directors_display_name_trgm_idx
    ON directors USING gin (lower(display_name) gin_trgm_ops);
