BEGIN;

ALTER TABLE aftro_rooms
    ADD COLUMN IF NOT EXISTS room_id uuid,
    ADD COLUMN IF NOT EXISTS saved_at timestamptz,
    ADD COLUMN IF NOT EXISTS sofa text CHECK (sofa IN ('compact', 'wide')),
    ADD COLUMN IF NOT EXISTS scan jsonb CHECK (jsonb_typeof(scan) = 'object');

COMMIT;
