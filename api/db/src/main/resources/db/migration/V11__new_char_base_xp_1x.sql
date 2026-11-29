-- New characters on the "dev" realm start at 1x base xp (was 150x from V4). Existing characters
-- keep their own characters.xp_rate_in_hundreds (assigned at registration), so only new chars change.
-- Ryan 2026-11-28: every multiplier defaults to 1x; players opt in via ::features.
UPDATE realms
SET
    player_xp_rate_in_hundreds = 100
WHERE name = 'dev';
