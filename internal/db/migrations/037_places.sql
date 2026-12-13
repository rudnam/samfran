-- Places (internal/place): they began as restaurants, and the tables said
-- so. Now everything is named for what it holds: places, their visits,
-- ratings, comments and photos, each pointing at its place by place_id.
ALTER TABLE restaurants RENAME TO places;
ALTER TABLE restaurant_visits RENAME TO place_visits;
ALTER TABLE place_visits RENAME COLUMN restaurant_id TO place_id;
ALTER TABLE restaurant_ratings RENAME TO place_ratings;
ALTER TABLE place_ratings RENAME COLUMN restaurant_id TO place_id;
ALTER TABLE restaurant_comments RENAME TO place_comments;
ALTER TABLE place_comments RENAME COLUMN restaurant_id TO place_id;
ALTER TABLE restaurant_photos RENAME TO place_photos;
ALTER TABLE place_photos RENAME COLUMN restaurant_id TO place_id;
ALTER TABLE restaurant_photo_parts RENAME TO place_photo_parts;

-- Their keys, indexes and id sequences too.
DO $$
DECLARE r record;
BEGIN
    FOR r IN SELECT c.conrelid::regclass AS tbl, c.conname FROM pg_constraint c
        WHERE c.conname LIKE '%restaurant%' AND c.connamespace = 'public'::regnamespace LOOP
        EXECUTE format('ALTER TABLE %s RENAME CONSTRAINT %I TO %I', r.tbl, r.conname, replace(r.conname, 'restaurant', 'place'));
    END LOOP;
    FOR r IN SELECT relname, relkind FROM pg_class
        WHERE relname LIKE '%restaurant%' AND relkind IN ('i', 'S') AND relnamespace = 'public'::regnamespace LOOP
        EXECUTE format(CASE r.relkind WHEN 'i' THEN 'ALTER INDEX %I RENAME TO %I' ELSE 'ALTER SEQUENCE %I RENAME TO %I' END,
            r.relname, replace(r.relname, 'restaurant', 'place'));
    END LOOP;
END $$;

-- The Us tab's history: restaurant_added and the rest are place_added…
UPDATE activity SET kind = 'place' || substr(kind, 11) WHERE kind LIKE 'restaurant\_%';

-- For the few seconds a deploy runs the previous release beside this one,
-- the old names still work, as views onto the new tables. A later release
-- drops them.
CREATE VIEW restaurants AS SELECT * FROM places;
CREATE VIEW restaurant_visits AS
    SELECT id, place_id AS restaurant_id, visited_on, note, added_by, created_at FROM place_visits;
CREATE VIEW restaurant_ratings AS
    SELECT place_id AS restaurant_id, user_id, stars, updated_at FROM place_ratings;
CREATE VIEW restaurant_comments AS
    SELECT id, place_id AS restaurant_id, user_id, body, created_at, visit_id FROM place_comments;
CREATE VIEW restaurant_photos AS
    SELECT id, place_id AS restaurant_id, visit_id, content_type, size, width, height, thumb, thumb_type, added_by, created_at FROM place_photos;
CREATE VIEW restaurant_photo_parts AS SELECT * FROM place_photo_parts;
