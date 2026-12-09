-- Per-friendship explicit mutual consent flags for two-person Movie Match (AF2-04 / V2-02).
-- Both match_consent_low and match_consent_high must be true (and status = 'ACCEPTED') to run Movie Match.
-- Unfriending deletes the friendship row, immediately revoking consent.
ALTER TABLE friendships
    ADD COLUMN match_consent_low boolean NOT NULL DEFAULT false,
    ADD COLUMN match_consent_high boolean NOT NULL DEFAULT false;
