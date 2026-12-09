-- Personal and shared film collections (AF2-07).
-- Private by default; visibility = 'FRIENDS' allows accepted friends read-only viewing.
-- Explicit collaborators (EDITOR / VIEWER) are managed in collection_members.
CREATE TABLE collections (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    title text NOT NULL CHECK (btrim(title) <> '' AND char_length(title) <= 80),
    description text CHECK (description IS NULL OR char_length(description) <= 400),
    visibility text NOT NULL DEFAULT 'PRIVATE' CHECK (visibility IN ('PRIVATE', 'FRIENDS')),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT statement_timestamp()
);

CREATE INDEX collections_owner_updated_idx ON collections (owner_id, updated_at DESC, id DESC);

CREATE TABLE collection_items (
    collection_id bigint NOT NULL REFERENCES collections (id) ON DELETE CASCADE,
    movie_id bigint NOT NULL REFERENCES movies (id) ON DELETE CASCADE,
    position integer NOT NULL DEFAULT 0 CHECK (position >= 0),
    added_by bigint REFERENCES users (id) ON DELETE SET NULL,
    added_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (collection_id, movie_id)
);

CREATE INDEX collection_items_order_idx ON collection_items (collection_id, position ASC, added_at ASC);

CREATE TABLE collection_members (
    collection_id bigint NOT NULL REFERENCES collections (id) ON DELETE CASCADE,
    user_id bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role text NOT NULL CHECK (role IN ('EDITOR', 'VIEWER')),
    added_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (collection_id, user_id)
);

CREATE INDEX collection_members_user_idx ON collection_members (user_id, collection_id);
