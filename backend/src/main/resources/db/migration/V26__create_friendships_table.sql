-- Private reciprocal friendships between active members (AF2-03 / V2-01).
-- Canonical (user_low_id < user_high_id) key guarantees no self-friending and no duplicate pairs.
CREATE TABLE friendships (
    user_low_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    user_high_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    requester_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status text NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED')),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    accepted_at timestamptz NULL,
    PRIMARY KEY (user_low_id, user_high_id),
    CHECK (user_low_id < user_high_id),
    CHECK (requester_id = user_low_id OR requester_id = user_high_id)
);

CREATE INDEX idx_friendships_high_status ON friendships (user_high_id, status);
CREATE INDEX idx_friendships_low_status ON friendships (user_low_id, status);
