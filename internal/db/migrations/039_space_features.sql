-- What a space uses (internal/space/features.go). Places is always on; the
-- rest are chosen once, right after the space is made (set_up), and changed
-- from the Us tab later. Spaces made before this keep everything.
ALTER TABLE spaces
    ADD COLUMN shifts BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN ride   BOOLEAN NOT NULL DEFAULT true,
    ADD COLUMN locks  BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN set_up BOOLEAN NOT NULL DEFAULT false;
UPDATE spaces SET shifts = true, ride = true, locks = true, set_up = true;

-- 締め申請通知 days are one workplace's; a new space starts with none.
ALTER TABLE shift_settings ALTER COLUMN closing_days SET DEFAULT '{}';
