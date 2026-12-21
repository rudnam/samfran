package watch

import (
	"context"
	"database/sql"
	"errors"

	"github.com/rudnam/samfran/internal/db"
	"github.com/rudnam/samfran/internal/space"
)

// Store keeps the queue. Every query is scoped by the space.
type Store struct{ db *sql.DB }

func NewStore(conn *sql.DB) *Store { return &Store{db: conn} }

// Taken is a video taken off the queue, with who added it, for Restore.
type Taken struct {
	Item
	addedBy sql.NullInt64
}

// Queue is the space's queue, next first.
func (s *Store) Queue(ctx context.Context, spaceID int64) ([]Item, error) {
	rows, err := s.db.QueryContext(ctx, `
		SELECT q.id, q.video_id, q.title, q.channel, coalesce(m.display_name, ''), coalesce(u.email, ''), q.created_at
		FROM watch_queue q
		LEFT JOIN users u ON u.id = q.added_by
		LEFT JOIN space_members m ON m.user_id = q.added_by AND m.space_id = q.space_id
		WHERE q.space_id = $1 ORDER BY q.sort, q.id`, spaceID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Item{}
	for rows.Next() {
		var it Item
		var name, email string
		if err := rows.Scan(&it.ID, &it.VideoID, &it.Title, &it.Channel, &name, &email, &it.CreatedAt); err != nil {
			return nil, err
		}
		if email != "" {
			it.AddedBy = space.DisplayName(name, email)
		}
		out = append(out, it)
	}
	return out, rows.Err()
}

func (s *Store) Count(ctx context.Context, spaceID int64) (int, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT count(*) FROM watch_queue WHERE space_id = $1`, spaceID).Scan(&n)
	return n, err
}

// Add puts a video at the end of the queue.
func (s *Store) Add(ctx context.Context, spaceID, userID int64, v Video) error {
	_, err := s.db.ExecContext(ctx, `
		INSERT INTO watch_queue (space_id, video_id, title, channel, added_by, sort)
		VALUES ($1, $2, $3, $4, $5, (SELECT coalesce(max(sort), 0) + 1 FROM watch_queue WHERE space_id = $1))`,
		spaceID, v.ID, v.Title, v.Channel, userID)
	return err
}

func (s *Store) take(ctx context.Context, spaceID int64, where string, args ...any) (Taken, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return Taken{}, err
	}
	defer tx.Rollback()
	var t Taken
	err = tx.QueryRowContext(ctx, `
		SELECT id, video_id, title, channel, added_by, created_at FROM watch_queue
		WHERE space_id = $1 AND `+where+` ORDER BY sort, id LIMIT 1`, append([]any{spaceID}, args...)...).
		Scan(&t.ID, &t.VideoID, &t.Title, &t.Channel, &t.addedBy, &t.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return Taken{}, db.ErrNotFound
	}
	if err != nil {
		return Taken{}, err
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM watch_queue WHERE id = $1`, t.ID); err != nil {
		return Taken{}, err
	}
	return t, tx.Commit()
}

// Take removes one video from the queue and returns it.
func (s *Store) Take(ctx context.Context, spaceID, id int64) (Taken, error) {
	return s.take(ctx, spaceID, `id = $2`, id)
}

// TakeFirst removes the next video from the queue and returns it.
func (s *Store) TakeFirst(ctx context.Context, spaceID int64) (Taken, error) {
	return s.take(ctx, spaceID, `1 = 1`)
}

// Restore puts a video taken with TakeFirst back at the front.
func (s *Store) Restore(ctx context.Context, spaceID int64, t Taken) error {
	_, err := s.db.ExecContext(ctx, `
		INSERT INTO watch_queue (space_id, video_id, title, channel, added_by, created_at, sort)
		VALUES ($1, $2, $3, $4, $5, $6, (SELECT coalesce(min(sort), 1) - 1 FROM watch_queue WHERE space_id = $1))`,
		spaceID, t.VideoID, t.Title, t.Channel, t.addedBy, t.CreatedAt.UTC())
	return err
}

// Up swaps a video with the one before it; the first stays first.
func (s *Store) Up(ctx context.Context, spaceID, id int64) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var sort int64
	err = tx.QueryRowContext(ctx, `SELECT sort FROM watch_queue WHERE space_id = $1 AND id = $2`, spaceID, id).Scan(&sort)
	if errors.Is(err, sql.ErrNoRows) {
		return db.ErrNotFound
	}
	if err != nil {
		return err
	}
	var prevID, prevSort int64
	err = tx.QueryRowContext(ctx, `
		SELECT id, sort FROM watch_queue WHERE space_id = $1 AND sort < $2
		ORDER BY sort DESC LIMIT 1`, spaceID, sort).Scan(&prevID, &prevSort)
	if errors.Is(err, sql.ErrNoRows) {
		return nil // first already
	}
	if err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `UPDATE watch_queue SET sort = $2 WHERE id = $1`, id, prevSort); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `UPDATE watch_queue SET sort = $2 WHERE id = $1`, prevID, sort); err != nil {
		return err
	}
	return tx.Commit()
}
