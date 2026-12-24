-- Who wrote a visit's note, when that isn't who logged the visit
-- (place_visits.added_by): the recap names them. NULL: whoever logged it.
ALTER TABLE place_visits ADD COLUMN note_by INTEGER REFERENCES users (id) ON DELETE SET NULL;
