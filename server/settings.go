package main

import (
	"context"

	"github.com/jackc/pgx/v5"
)

func (s *server) initializeSettings(ctx context.Context) error {
	_, err := s.db.Exec(ctx, `INSERT INTO settings(friends_only,timezone,start_hour,end_hour,window_seconds)
 VALUES ($1::text::boolean,$2,$3::text::integer,$4::text::integer,$5::text::integer)
 ON CONFLICT DO NOTHING`, setting("FRIENDS_ONLY", "true"), setting("TIMEZONE", "UTC"),
		setting("START_HOUR", "9"), setting("END_HOUR", "21"), setting("WINDOW_SECONDS", "120"))
	return err
}

func (s *server) schedule(ctx context.Context) error {
	return pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, "SELECT FROM settings FOR SHARE"); err != nil {
			return err
		}
		return s.scheduleDays(ctx, tx)
	})
}

func (s *server) scheduleDays(ctx context.Context, tx pgx.Tx) error {
	_, err := tx.Exec(ctx, `
 WITH days AS (
   SELECT ($1::timestamptz AT TIME ZONE timezone)::date + n AS day, timezone, start_hour, end_hour, window_seconds
   FROM settings, generate_series(-1,30) n
 ), missing AS MATERIALIZED (
   SELECT * FROM days WHERE NOT EXISTS (SELECT FROM prompts WHERE prompts.day=days.day)
 ), schedule AS MATERIALIZED (
   SELECT day, window_seconds, extract(epoch FROM coalesce((
       SELECT instant + make_interval(secs => floor(random()*60))
       FROM generate_series(day::timestamp AT TIME ZONE timezone,
            ((day+1)::timestamp AT TIME ZONE timezone) - interval '1 minute', interval '1 minute') instant
       WHERE extract(hour FROM instant AT TIME ZONE timezone) BETWEEN start_hour AND end_hour-1
       ORDER BY random() LIMIT 1
   ), (day + make_interval(hours => start_hour)) AT TIME ZONE timezone))::bigint AS start_at
   FROM missing
 )
 INSERT INTO prompts SELECT day,start_at,start_at+window_seconds FROM schedule ON CONFLICT(day) DO NOTHING`, s.now())
	return err
}
