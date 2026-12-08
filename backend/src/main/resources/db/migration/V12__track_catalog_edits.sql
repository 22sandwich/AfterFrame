ALTER TABLE movies
    ADD COLUMN catalog_revision bigint NOT NULL DEFAULT 0,
    ADD COLUMN editorial_fields text[] NOT NULL DEFAULT '{}',
    ADD COLUMN edited_at timestamptz,
    ADD CONSTRAINT movie_editorial_fields CHECK (
        editorial_fields <@ ARRAY['title', 'originalTitle', 'year', 'runtimeMinutes']
    );

ALTER TABLE directors
    ADD COLUMN catalog_revision bigint NOT NULL DEFAULT 0,
    ADD COLUMN editorial_fields text[] NOT NULL DEFAULT '{}',
    ADD COLUMN edited_at timestamptz,
    ADD CONSTRAINT director_editorial_fields CHECK (editorial_fields <@ ARRAY['name']);

CREATE FUNCTION advance_catalog_revision() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    NEW.catalog_revision := OLD.catalog_revision + 1;
    RETURN NEW;
END;
$$;

CREATE TRIGGER movie_catalog_revision
    BEFORE UPDATE ON movies
    FOR EACH ROW WHEN (
        ROW(OLD.title, OLD.original_title, OLD.year, OLD.runtime_minutes, OLD.editorial_fields)
        IS DISTINCT FROM ROW(NEW.title, NEW.original_title, NEW.year, NEW.runtime_minutes, NEW.editorial_fields)
    ) EXECUTE FUNCTION advance_catalog_revision();

CREATE TRIGGER director_catalog_revision
    BEFORE UPDATE ON directors
    FOR EACH ROW WHEN (
        ROW(OLD.display_name, OLD.editorial_fields) IS DISTINCT FROM ROW(NEW.display_name, NEW.editorial_fields)
    ) EXECUTE FUNCTION advance_catalog_revision();

CREATE INDEX movies_title_year_quality_idx ON movies (lower(btrim(title)), year) WHERE year IS NOT NULL;
