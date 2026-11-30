-- The ride alarm (internal/bus): whether a stop's alarm sound also plays
-- out loud (through the speaker, even on silent), rather than only in
-- earphones or headphones. Off: earphones only, as the app now does.
ALTER TABLE bus_saved_stops ADD COLUMN sound_aloud BOOLEAN NOT NULL DEFAULT false;
