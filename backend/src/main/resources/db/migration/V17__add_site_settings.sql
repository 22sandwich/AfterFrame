CREATE TABLE site_settings (
    id integer PRIMARY KEY CHECK (id = 1),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    registration_paused boolean NOT NULL DEFAULT false,
    maintenance_mode boolean NOT NULL DEFAULT false,
    announcement text CHECK (char_length(announcement) <= 500)
);

INSERT INTO site_settings (id) VALUES (1);
