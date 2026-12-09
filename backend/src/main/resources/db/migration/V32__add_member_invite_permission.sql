-- Delegated invitation issuance permissions for trusted members.
-- invitation_limit = 0 means unlimited; 1..100 caps non-revoked invitations issued by the member.
ALTER TABLE users
    ADD COLUMN can_issue_invitations boolean NOT NULL DEFAULT false,
    ADD COLUMN invitation_limit integer NOT NULL DEFAULT 3
        CHECK (invitation_limit BETWEEN 0 AND 100);
