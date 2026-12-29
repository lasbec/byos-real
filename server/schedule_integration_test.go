//go:build integration

package main

import (
	"testing"
	"time"
)

func TestLocalSchedule(t *testing.T) {
	ctx := t.Context()
	for _, tc := range []struct {
		zone       string
		date       string
		start, end int
		skipped    bool
	}{
		{"Pacific/Kiritimati", "2026-03-29", 0, 1, false},
		{"Europe/Berlin", "2026-03-29", 1, 3, false},
		{"Europe/Berlin", "2026-03-29", 2, 3, true},
		{"Europe/Berlin", "2026-10-25", 2, 3, false},
		{"Australia/Lord_Howe", "2026-10-04", 2, 3, false},
		{"America/New_York", "2026-11-01", 23, 24, false},
	} {
		t.Run(tc.zone+"/"+tc.date, func(t *testing.T) {
			db := testDatabase(t)
			zone, err := time.LoadLocation(tc.zone)
			if err != nil {
				t.Fatal(err)
			}
			start, err := time.ParseInLocation(time.DateOnly, tc.date, zone)
			if err != nil {
				t.Fatal(err)
			}
			s := &server{db: db, now: func() time.Time { return start }}
			_, err = db.Exec(ctx, `INSERT INTO settings (timezone,start_hour,end_hour,window_seconds,friends_only)
 VALUES ($1,$2,$3,120,true)`, tc.zone, tc.start, tc.end)
			if err != nil {
				t.Fatal(err)
			}
			if err := s.schedule(ctx); err != nil {
				t.Fatal(err)
			}
			rows, err := db.Query(ctx, "SELECT start_at,deadline FROM prompts ORDER BY day")
			if err != nil {
				t.Fatal(err)
			}
			defer rows.Close()
			var count int
			for rows.Next() {
				var p Prompt
				if err := rows.Scan(&p.Start, &p.Deadline); err != nil {
					t.Fatal(err)
				}
				local := time.Unix(p.Start, 0).In(zone)
				day := start.AddDate(0, 0, count-1)
				if local.Format(time.DateOnly) != day.Format(time.DateOnly) || p.Deadline-p.Start != 120 {
					t.Fatalf("invalid prompt on %s: %v", day, p)
				}
				if tc.skipped && day.Equal(start) {
					if local.Hour() != 3 || local.Minute() != 0 || local.Second() != 0 {
						t.Fatalf("skipped window should use first available instant, got %v", local)
					}
				} else if local.Hour() < tc.start || local.Hour() >= tc.end {
					t.Fatalf("prompt outside local hours [%d,%d): %v", tc.start, tc.end, local)
				}
				count++
			}
			if err := rows.Err(); err != nil || count != 32 {
				t.Fatalf("scheduled %d days, %v", count, err)
			}
		})
	}
}
