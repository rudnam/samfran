ALTER TABLE restaurant_comments
    ADD COLUMN visit_id BIGINT REFERENCES restaurant_visits (id) ON DELETE CASCADE;

CREATE INDEX restaurant_comments_visit_id_idx
    ON restaurant_comments (visit_id, created_at)
    WHERE visit_id IS NOT NULL;
