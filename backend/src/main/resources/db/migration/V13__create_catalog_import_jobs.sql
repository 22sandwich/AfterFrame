CREATE TABLE catalog_import_jobs (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    created_by bigint NOT NULL CHECK (created_by > 0),
    state text NOT NULL CHECK (state IN ('PREVIEWING', 'PAUSED', 'READY', 'APPLYING', 'FINISHED')),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    retry_at timestamptz
);

CREATE INDEX catalog_import_jobs_state_idx ON catalog_import_jobs (state, id);

CREATE TABLE catalog_import_items (
    job_id bigint NOT NULL REFERENCES catalog_import_jobs (id),
    qid text NOT NULL CHECK (qid ~ '^Q[1-9][0-9]{0,18}$'),
    state text NOT NULL CHECK (state IN ('PENDING', 'READY', 'INVALID', 'APPLIED', 'SUPERSEDED', 'FAILED')),
    occurrences integer NOT NULL CHECK (occurrences BETWEEN 1 AND 500),
    title text,
    existing_film boolean,
    reason text,
    snapshot jsonb,
    PRIMARY KEY (job_id, qid),
    CHECK ((state = 'READY') = (snapshot IS NOT NULL))
);

CREATE INDEX catalog_import_items_state_idx ON catalog_import_items (job_id, state, qid);
