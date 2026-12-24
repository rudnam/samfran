-- One visit note was typed on one member's phone but written by the other,
-- so the recap showed it under the wrong name. This credits it to the
-- space's other member. It changes nothing once the note is credited
-- correctly, and nothing on a database without that visit.
UPDATE place_visits
SET added_by = (
    SELECT m.user_id FROM space_members m JOIN places p ON p.space_id = m.space_id
    WHERE p.id = place_visits.place_id AND m.user_id <> place_visits.added_by
)
WHERE place_id = 2
  AND date(visited_on) = '2026-04-26'
  AND note <> ''
  AND added_by = (SELECT added_by FROM places WHERE id = 2)
  AND (
    SELECT count(*) FROM space_members m JOIN places p ON p.space_id = m.space_id
    WHERE p.id = 2
  ) = 2;
