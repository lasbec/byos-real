//go:build integration

package main

import (
	"encoding/json"
	"net/http/httptest"
	"testing"
	"time"
)

func BenchmarkCommunityFeed(b *testing.B) {
	ctx := b.Context()
	db := testDatabase(b)
	_, err := db.Exec(ctx, `
 INSERT INTO settings (timezone,start_hour,end_hour,window_seconds,friends_only) VALUES ('UTC',9,21,120,true);
 INSERT INTO prompts SELECT date '1970-01-01' + n, n*86400, n*86400+120 FROM generate_series(-30,30) n;
 INSERT INTO members(name,password_hash) SELECT 'member'||n, 'unused' FROM generate_series(1,1000) n;
 INSERT INTO posts(author,prompt,late) SELECT name,start_at,false FROM members,prompts WHERE start_at<=0;
 INSERT INTO approvals SELECT 'member1','member'||n FROM generate_series(2,101) n;
 INSERT INTO approvals SELECT friend,member FROM approvals;
 ANALYZE posts;
 ANALYZE approvals;
 ANALYZE members`)
	if err != nil {
		b.Fatal(err)
	}
	if _, err := db.Exec(ctx, "INSERT INTO sessions(digest,member) VALUES ($1,'member1')", digest("session")); err != nil {
		b.Fatal(err)
	}
	s := &server{db: db, now: func() time.Time { return time.Unix(60, 0) }}
	api := s.routes()
	for _, tc := range []struct {
		name        string
		friendsOnly bool
		want        int
	}{
		{"friends", true, 101},
		{"everyone", false, 1000},
	} {
		b.Run(tc.name, func(b *testing.B) {
			if _, err := db.Exec(b.Context(), "UPDATE settings SET friends_only=$1", tc.friendsOnly); err != nil {
				b.Fatal(err)
			}
			req := httptest.NewRequest("GET", "/api/v1/updates", nil)
			req.Header.Set("Authorization", "Bearer session")
			b.ReportAllocs()
			var res *httptest.ResponseRecorder
			for b.Loop() {
				res = httptest.NewRecorder()
				api.ServeHTTP(res, req)
				if res.Code != 200 {
					b.Fatalf("feed returned %d", res.Code)
				}
			}
			var updates Updates
			if err := json.Unmarshal(res.Body.Bytes(), &updates); err != nil || len(updates.Posts) != tc.want || len(updates.Upcoming) != 30 {
				b.Fatalf("got %d posts and %d prompts, %v", len(updates.Posts), len(updates.Upcoming), err)
			}
		})
	}
}
