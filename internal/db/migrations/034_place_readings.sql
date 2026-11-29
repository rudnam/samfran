-- How each place's name and area are read, in hiragana
-- (internal/restaurant/reading.go), so the list's search finds 松屋 by
-- "まつや" or "matsuya", and 浜松市 by "hamamatsu". reading_of and
-- area_reading_of are the name and area the readings were made for: a
-- renamed place is read again. Empty until read, and for text with no kanji,
-- which the apps match as it is.
ALTER TABLE restaurants ADD COLUMN reading TEXT NOT NULL DEFAULT '';
ALTER TABLE restaurants ADD COLUMN reading_of TEXT;
ALTER TABLE restaurants ADD COLUMN area_reading TEXT NOT NULL DEFAULT '';
ALTER TABLE restaurants ADD COLUMN area_reading_of TEXT;
