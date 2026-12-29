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
		return s.scheduleDays(ctx, tx)
	})
}

func (s *server) scheduleDays(ctx context.Context, tx pgx.Tx) error {
	_, err := tx.Exec(ctx, `
 WITH days AS (
   SELECT ($1::timestamptz AT TIME ZONE timezone)::date + n AS day, timezone, start_hour,
          (end_hour-start_hour)*3600 AS span, window_seconds
   FROM settings, generate_series(-1,30) n
 ), schedule AS MATERIALIZED (
   SELECT day, window_seconds, extract(epoch FROM (
       (day + make_interval(hours => start_hour, secs => floor(random()*span))) AT TIME ZONE timezone
   ))::bigint AS start_at
   FROM days WHERE NOT EXISTS (SELECT FROM prompts WHERE prompts.day=days.day)
 )
 INSERT INTO prompts SELECT day,start_at,start_at+window_seconds FROM schedule ON CONFLICT(day) DO NOTHING`, s.now())
	return err
}
