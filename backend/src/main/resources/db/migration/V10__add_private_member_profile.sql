ALTER TABLE users
    ADD COLUMN display_name text CHECK (display_name IS NULL OR char_length(display_name) BETWEEN 1 AND 40),
    ADD COLUMN avatar_png bytea CHECK (avatar_png IS NULL OR octet_length(avatar_png) BETWEEN 1 AND 157000);
