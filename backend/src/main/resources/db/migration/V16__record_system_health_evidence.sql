CREATE TABLE account_mail_observations (
    flow text NOT NULL CHECK (flow IN ('REGISTRATION', 'PASSWORD_RESET')),
    transport text NOT NULL CHECK (transport IN ('RESEND', 'SMTP', 'OTHER')),
    accepted boolean NOT NULL,
    observed_at timestamptz NOT NULL,
    PRIMARY KEY (flow, transport)
);

CREATE TABLE system_recovery_evidence (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source text NOT NULL CHECK (source IN ('RAILWAY_VOLUME_BACKUP', 'POSTGRES_LOGICAL_BACKUP', 'ISOLATED_POSTGRES_RESTORE')),
    observed_at timestamptz NOT NULL,
    succeeded boolean NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    UNIQUE (source, observed_at)
);

CREATE INDEX system_recovery_evidence_observed_idx ON system_recovery_evidence (observed_at DESC, id DESC);
