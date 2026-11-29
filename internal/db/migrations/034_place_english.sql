-- Each place's name and area in English, as Google Places gives them
-- (internal/restaurant/english.go), for the list's search: "starbucks" finds
-- スターバックス by "Starbucks". english_of is the name and
-- area they were looked up for: a renamed place is looked up again. Empty
-- until looked up, and when Google has no English for it.
ALTER TABLE restaurants ADD COLUMN name_en TEXT NOT NULL DEFAULT '';
ALTER TABLE restaurants ADD COLUMN area_en TEXT NOT NULL DEFAULT '';
ALTER TABLE restaurants ADD COLUMN english_of TEXT;
