//go:build integration

package main

import (
	"bytes"
	"net/http/httptest"
	"os"
	"path/filepath"
	"slices"
	"testing"
	"time"
)

func TestUploadRecovery(t *testing.T) {
	ctx := t.Context()
	db := testDatabase(t)
	exec := func(sql string, args ...any) {
		t.Helper()
		if _, err := db.Exec(ctx, sql, args...); err != nil {
			t.Fatal(err)
		}
	}
	exec("INSERT INTO members(name,password_hash) VALUES ('alice','unused')")
	exec("INSERT INTO sessions(digest,member) VALUES ($1,'alice')", digest("session"))
	exec("INSERT INTO prompts VALUES ('1970-01-01',10,130)")
	media := t.TempDir()
	s := &server{db, media, func() time.Time { return time.Unix(60, 0) }, make(chan struct{}, 2)}
	api := s.routes()
	body, boundary := multipartPhotos(t, "front", "rear")
	upload := func() int {
		req := httptest.NewRequest("POST", "/api/v1/posts/10", bytes.NewReader(body.Bytes()))
		req.Header.Set("Authorization", "Bearer session")
		req.Header.Set("Content-Type", "multipart/form-data; boundary="+boundary)
		res := httptest.NewRecorder()
		api.ServeHTTP(res, req)
		return res.Code
	}
	exec(`CREATE FUNCTION fail_commit() RETURNS trigger LANGUAGE plpgsql AS $$
 BEGIN RAISE EXCEPTION 'simulated failure after writing photos'; END $$;
 CREATE CONSTRAINT TRIGGER fail_upload AFTER INSERT ON posts DEFERRABLE INITIALLY DEFERRED
 FOR EACH ROW EXECUTE FUNCTION fail_commit()`)
	if got := upload(); got != 500 {
		t.Fatalf("failed commit returned %d", got)
	}
	var orphan string
	if err := db.QueryRow(ctx, "SELECT id::text FROM pending_deletions").Scan(&orphan); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(filepath.Join(media, orphan, "rear")); err != nil {
		t.Fatal(err)
	}
	exec("UPDATE pending_deletions SET due_at=now()")
	s.media = filepath.Join(media, orphan, "front")
	if err := s.removeDue(ctx); err == nil {
		t.Fatal("expected cleanup failure with inaccessible media directory")
	}
	s.media = media
	exec("DROP TRIGGER fail_upload ON posts")
	results := make(chan int, 2)
	start := make(chan struct{})
	for range 2 {
		go func() {
			<-start
			results <- upload()
		}()
	}
	close(start)
	codes := []int{<-results, <-results}
	slices.Sort(codes)
	if !slices.Equal(codes, []int{201, 409}) {
		t.Fatalf("concurrent uploads returned %v", codes)
	}
	exec("UPDATE pending_deletions SET due_at=now()")
	if err := s.cleanup(ctx); err != nil {
		t.Fatal(err)
	}
	var published string
	if err := db.QueryRow(ctx, "SELECT id::text FROM posts").Scan(&published); err != nil {
		t.Fatal(err)
	}
	dirs, err := os.ReadDir(media)
	if err != nil || len(dirs) != 1 || dirs[0].Name() != published {
		t.Fatalf("expected only published media %s, got %v, %v", published, dirs, err)
	}
	for _, camera := range []string{"front", "rear"} {
		if _, err := os.Stat(filepath.Join(media, published, camera)); err != nil {
			t.Fatal(err)
		}
	}
}
