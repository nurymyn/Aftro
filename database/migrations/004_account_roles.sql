BEGIN;

ALTER TABLE aftro_accounts
    ADD COLUMN IF NOT EXISTS display_name text CHECK (char_length(display_name) BETWEEN 1 AND 80),
    ADD COLUMN IF NOT EXISTS role text NOT NULL DEFAULT 'user' CHECK (role IN ('admin', 'user'));

COMMIT;
