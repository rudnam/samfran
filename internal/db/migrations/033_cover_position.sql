-- Focal point (0–100%) for cropping a place's cover photo.
ALTER TABLE restaurants
  ADD COLUMN cover_x SMALLINT NOT NULL DEFAULT 50 CHECK (cover_x BETWEEN 0 AND 100),
  ADD COLUMN cover_y SMALLINT NOT NULL DEFAULT 50 CHECK (cover_y BETWEEN 0 AND 100);
