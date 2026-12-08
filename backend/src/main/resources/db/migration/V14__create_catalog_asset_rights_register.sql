CREATE TABLE catalog_assets (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind text NOT NULL CHECK (kind IN ('POSTER', 'PORTRAIT')),
    subject_qid text NOT NULL CHECK (subject_qid ~ '^Q[1-9][0-9]{0,18}$'),
    source_url text NOT NULL CHECK (length(source_url) <= 500),
    author text NOT NULL CHECK (length(btrim(author)) BETWEEN 1 AND 200),
    license text NOT NULL CHECK (license IN ('CC BY 2.0', 'CC BY 3.0', 'CC BY 4.0', 'CC BY-SA 4.0')),
    allowed_use text NOT NULL CHECK (allowed_use IN ('CATALOG_DISPLAY', 'REFERENCE_ONLY')),
    modifications text CHECK (length(modifications) <= 200),
    image_key text UNIQUE CHECK (image_key IN ('christopher-nolan', 'bong-joon-ho')),
    state text NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING', 'APPROVED', 'WITHDRAWN')),
    recorded_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    reviewed_at timestamptz,
    reviewed_by bigint CHECK (reviewed_by > 0),
    withdrawn_at timestamptz,
    withdrawn_by bigint CHECK (withdrawn_by > 0),
    UNIQUE (kind, subject_qid, source_url),
    CHECK (image_key IS NULL OR (kind = 'PORTRAIT' AND allowed_use = 'CATALOG_DISPLAY')),
    CHECK (state <> 'APPROVED' OR reviewed_at IS NOT NULL),
    CHECK (state <> 'WITHDRAWN' OR withdrawn_at IS NOT NULL)
);

CREATE INDEX catalog_assets_subject_idx ON catalog_assets (kind, subject_qid, state);

INSERT INTO catalog_assets
    (kind, subject_qid, source_url, author, license, allowed_use, modifications, image_key, state, reviewed_at)
VALUES
    ('POSTER', 'Q282456', 'https://commons.wikimedia.org/wiki/File:Peach_Bunny_Poster.jpg',
        'Blender Foundation / bigbuckbunny.org', 'CC BY 3.0', 'CATALOG_DISPLAY', NULL, NULL, 'APPROVED', statement_timestamp()),
    ('PORTRAIT', 'Q25191', 'https://commons.wikimedia.org/wiki/File:ChristopherNolan-byPhilipRomano_(cropped).jpg',
        'PhilipRomano', 'CC BY-SA 4.0', 'CATALOG_DISPLAY', 'Resized', 'christopher-nolan', 'APPROVED', statement_timestamp()),
    ('PORTRAIT', 'Q495980', 'https://commons.wikimedia.org/wiki/File:Bong_Joon-ho_2017.jpg',
        'Dick Thomas Johnson', 'CC BY 2.0', 'CATALOG_DISPLAY', 'Resized', 'bong-joon-ho', 'APPROVED', statement_timestamp());
