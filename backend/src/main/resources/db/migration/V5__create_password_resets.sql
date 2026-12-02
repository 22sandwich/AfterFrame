ALTER TABLE users
    ADD COLUMN credential_version bigint NOT NULL DEFAULT 0 CHECK (credential_version >= 0);

CREATE TABLE password_resets (
    user_id bigint PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    requested_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > requested_at)
);
