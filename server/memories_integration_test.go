//go:build integration

package main

import (
	"archive/zip"
	"bytes"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

func TestMemoryPeriods(t *testing.T) {
	db := testDatabase(t)
	s := &server{db: db, media: t.TempDir()}
	_, err := db.Exec(t.Context(), `
 INSERT INTO members(name,password_hash) VALUES ('alice','unused'), ('bob','unused');
 INSERT INTO prompts SELECT day,instant,instant+120 FROM (
   SELECT day::date,extract(epoch FROM day::timestamp AT TIME ZONE 'Asia/Tokyo')::bigint AS instant
   FROM (VALUES ('2025-12-31'),('2026-01-01'),('2026-01-02'),('2026-02-01')) AS dates(day)
 ) days;
 INSERT INTO posts(author,prompt,late) SELECT name,start_at,false FROM prompts CROSS JOIN members`)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(t.Context(), "INSERT INTO sessions(digest,member) VALUES ($1,'alice')", digest("token")); err != nil {
		t.Fatal(err)
	}
	rows, err := db.Query(t.Context(), "SELECT id::text FROM posts WHERE author='alice'")
	if err != nil {
		t.Fatal(err)
	}
	defer rows.Close()
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			t.Fatal(err)
		}
		dir := filepath.Join(s.media, id)
		if err := os.Mkdir(dir, 0700); err != nil {
			t.Fatal(err)
		}
		for _, camera := range []string{"front", "rear"} {
			if err := os.WriteFile(filepath.Join(dir, camera), []byte(camera), 0600); err != nil {
				t.Fatal(err)
			}
		}
	}
	if err := rows.Err(); err != nil {
		t.Fatal(err)
	}

	api := s.routes()
	for _, tc := range []struct {
		path   string
		code   int
		photos int
	}{
		{"2026", 200, 6}, {"2026-01", 200, 4}, {"2025-12", 200, 2}, {"2026-03", 404, 0},
		{"2026-13", 400, 0}, {"2026?camera=rear", 400, 0},
	} {
		req := httptest.NewRequest("GET", "/api/v1/memories/"+tc.path, nil)
		req.Header.Set("Authorization", "Bearer token")
		rec := httptest.NewRecorder()
		api.ServeHTTP(rec, req)
		if rec.Code != tc.code {
			t.Fatalf("%s: status %d, want %d", tc.path, rec.Code, tc.code)
		}
		if tc.photos == 0 {
			continue
		}
		zipFile, err := zip.NewReader(bytes.NewReader(rec.Body.Bytes()), int64(rec.Body.Len()))
		if err != nil {
			t.Fatal(err)
		}
		if len(zipFile.File) != tc.photos {
			t.Fatalf("%s: got %d files, want %d", tc.path, len(zipFile.File), tc.photos)
		}
	}
}
