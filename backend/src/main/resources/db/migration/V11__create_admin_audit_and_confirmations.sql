CREATE TABLE admin_audit_events (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id bigint NOT NULL CHECK (actor_id > 0),
    action text NOT NULL CHECK (action ~ '^[A-Z_]{1,48}$'),
    target_type text NOT NULL CHECK (target_type ~ '^[A-Z_]{1,32}$'),
    target_id bigint NOT NULL CHECK (target_id > 0),
    result text NOT NULL CHECK (result IN ('SUCCEEDED', 'REJECTED')),
    request_id uuid NOT NULL UNIQUE,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp()
);

CREATE INDEX admin_audit_actor_idx ON admin_audit_events (actor_id, id DESC);
CREATE INDEX admin_audit_action_idx ON admin_audit_events (action, id DESC);
CREATE INDEX admin_audit_time_idx ON admin_audit_events (occurred_at);

CREATE FUNCTION reject_admin_audit_changes() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Admin audit records are append-only';
END;
$$;

CREATE TRIGGER admin_audit_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON admin_audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION reject_admin_audit_changes();

CREATE TABLE admin_action_confirmations (
    actor_id bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    session_hash bytea NOT NULL CHECK (octet_length(session_hash) = 32),
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    action text NOT NULL CHECK (action ~ '^[A-Z_]{1,48}$'),
    target_id bigint NOT NULL CHECK (target_id > 0),
    change_key text NOT NULL CHECK (change_key ~ '^[A-Z_]{1,48}$'),
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (actor_id, session_hash)
);

CREATE INDEX admin_confirmation_expiry_idx ON admin_action_confirmations (expires_at);
