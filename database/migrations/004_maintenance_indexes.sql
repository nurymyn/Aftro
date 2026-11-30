BEGIN;

-- Support cleanup of expired rate-limit windows and account deletion cascades.
CREATE INDEX IF NOT EXISTS aftro_auth_attempts_window ON aftro_auth_attempts (window_start);
CREATE INDEX IF NOT EXISTS aftro_sessions_account ON aftro_sessions (account_id);

-- Show when each account was registered and when each offline room was imported.
ALTER TABLE aftro_accounts ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now();
ALTER TABLE aftro_offline_rooms ADD COLUMN IF NOT EXISTS imported_at timestamptz NOT NULL DEFAULT now();

COMMIT;
