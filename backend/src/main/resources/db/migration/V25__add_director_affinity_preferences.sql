-- Independent user preferences for Director Affinity (AF2-05 / V2-03 & V2-04).
-- Hiding navigation visibility does not alter sharing permissions; sharing is off by default.
ALTER TABLE users
    ADD COLUMN director_ranking_nav_visible boolean NOT NULL DEFAULT true,
    ADD COLUMN director_ranking_share_visible boolean NOT NULL DEFAULT false;
