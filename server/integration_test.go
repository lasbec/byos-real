//go:build integration

package main

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/json"
	"fmt"
	"io"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"golang.org/x/crypto/bcrypt"
)

func testDatabase(t testing.TB) *pgxpool.Pool {
	t.Helper()
	db := emptyDatabase(t)
	if err := migrate(t.Context(), db, migrations); err != nil {
		t.Fatal(err)
	}
	return db
}

func emptyDatabase(t testing.TB) *pgxpool.Pool {
	t.Helper()
	ctx := t.Context()
	cfg, err := pgxpool.ParseConfig(os.Getenv("DATABASE_URL"))
	if err != nil {
		t.Fatal(err)
	}
	ns := pgx.Identifier{"test_" + rand.Text()}.Sanitize()
	admin, err := pgxpool.NewWithConfig(ctx, cfg.Copy())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(admin.Close)
	if _, err = admin.Exec(ctx, "CREATE SCHEMA "+ns); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if _, err := admin.Exec(context.Background(), "DROP SCHEMA "+ns+" CASCADE"); err != nil {
			t.Error(err)
		}
	})
	cfg.ConnConfig.RuntimeParams["search_path"] = ns
	db, err := pgxpool.NewWithConfig(ctx, cfg)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(db.Close)
	return db
}

func TestPrivateFeed(t *testing.T) {
	ctx := t.Context()
	db := testDatabase(t)
	exec := func(sql string, args ...any) {
		t.Helper()
		if _, err := db.Exec(ctx, sql, args...); err != nil {
			t.Fatal(err)
		}
	}
	hash, err := bcrypt.GenerateFromPassword([]byte("test password"), bcrypt.MinCost)
	if err != nil {
		t.Fatal(err)
	}
	exec("INSERT INTO members(name,password_hash) VALUES ('alice',$1),('bob',$1)", string(hash))
	now := time.Date(2026, 1, 1, 22, 0, 0, 0, time.UTC)
	s := &server{db, t.TempDir(), func() time.Time { return now }, make(chan struct{}, 1)}
	t.Setenv("FRIENDS_ONLY", "true")
	t.Setenv("START_HOUR", "9")
	t.Setenv("END_HOUR", "21")
	t.Setenv("WINDOW_SECONDS", "120")
	t.Setenv("TIMEZONE", "UTC")
	if err := s.initializeSettings(ctx); err != nil {
		t.Fatal(err)
	}
	if err := s.schedule(ctx); err != nil {
		t.Fatal(err)
	}
	api := s.routes()
	call := func(token, method, path, kind string, body io.Reader, expect int, out any) {
		t.Helper()
		req := httptest.NewRequest(method, "/api/v1/"+path, body)
		req.Header.Set("Authorization", "Bearer "+token)
		req.Header.Set("Content-Type", kind)
		res := httptest.NewRecorder()
		api.ServeHTTP(res, req)
		if res.Code != expect || res.Header().Get("Cache-Control") != "private, no-store" {
			t.Fatalf("%s %s: %d, want %d", method, path, res.Code, expect)
		}
		if out != nil {
			if err := json.Unmarshal(res.Body.Bytes(), out); err != nil {
				t.Fatal(err)
			}
		}
		if res.Header().Get("Content-Type") == "image/jpeg" && res.Body.Len() == 0 {
			t.Fatal("empty photo")
		}
	}
	login := func(name string) string {
		var result struct{ Token string }
		call("", "POST", "session", "application/json", bytes.NewBufferString(fmt.Sprintf(`{"username":"%s","password":"test password"}`, name)), 200, &result)
		return result.Token
	}
	register := func(name, code string, want int) {
		t.Helper()
		body := fmt.Sprintf(`{"username":"%s","password":"test password","invitation":"%s","shareLocality":false}`, name, code)
		call("", "POST", "registrations", "application/json", bytes.NewBufferString(body), want, nil)
	}
	exec("INSERT INTO invitations(code) VALUES ('only-once')")
	register("alice", "only-once", 409)
	register("carol", "only-once", 201)
	register("dave", "only-once", 403)
	exec("UPDATE settings SET registration='closed'")
	register("dave", "", 403)
	exec("UPDATE settings SET registration='approval'")
	register("dave", "", 202)
	call("", "POST", "session", "application/json", bytes.NewBufferString(`{"username":"dave","password":"test password"}`), 401, nil)
	exec("UPDATE members SET pending=false WHERE name='dave'")
	login("dave")
	exec("UPDATE settings SET registration='open'")
	call("", "POST", "registrations", "application/json", bytes.NewBufferString(
		`{"username":"erin","password":"test password"}`), 400, nil)
	call("", "POST", "registrations", "application/json", bytes.NewBufferString(
		`{"username":"erin","password":"test password","shareLocality":true,"firstCamera":"rear","displayName":"Erin","bio":"Welcome"}`), 201, nil)
	erin := login("erin")
	var profile Profile
	call(erin, "GET", "profiles/erin", "", nil, 200, &profile)
	if profile.ShareLocality == nil || !*profile.ShareLocality || profile.DisplayName != "Erin" || profile.Bio != "Welcome" || profile.FirstCamera != "rear" {
		t.Fatal(profile)
	}
	call(erin, "PUT", "profiles/erin", "application/json", bytes.NewBufferString(`{"displayName":"","bio":""}`), 400, nil)
	call(erin, "PUT", "profiles/erin", "application/json", bytes.NewBufferString(`{"displayName":"","bio":"","firstCamera":"other","shareLocality":false}`), 400, nil)
	alice, bob := login("alice"), login("bob")
	feed := func(token string, count int) Updates {
		t.Helper()
		var u Updates
		call(token, "GET", "updates", "", nil, 200, &u)
		if len(u.Upcoming) != 30 || len(u.Posts) != count || u.Unlocked != (count > 0) {
			t.Fatalf("unexpected updates: %+v", u)
		}
		return u
	}
	u := feed(alice, 0)
	now = time.Unix(u.Current.Start, 0)
	choose := func(text string, want int) {
		call(bob, "PUT", fmt.Sprint("excuses/", u.Current.Start), "application/json", bytes.NewBufferString(fmt.Sprintf(`{"text":%q}`, text)), want, nil)
	}
	for _, text := range []string{"One", "Two", "Three", "Four", "Two", "", "Two"} {
		choose(text, 204)
	}
	locked := feed(bob, 0)
	if fmt.Sprint(locked.Recent) != "[Two Four Three]" || locked.Pending != "Two" {
		t.Fatal(locked)
	}
	now = time.Unix(u.Current.Deadline+5, 0)
	upload := func(token string, code int) Post {
		t.Helper()
		body, boundary := multipartPhotos(t, "front", "rear")
		var p Post
		var out any
		if code == 201 {
			out = &p
		}
		call(token, "POST", fmt.Sprintf("posts/%d", u.Current.Start), "multipart/form-data; boundary="+boundary, body, code, out)
		return p
	}
	a := upload(alice, 201)
	if a.Late {
		t.Fatal("upload within grace period marked late")
	}
	upload(alice, 409)
	photo := "photos/" + a.ID + "/rear"
	call("", "GET", photo, "", nil, 401, nil)
	call(bob, "GET", photo, "", nil, 404, nil)
	exec("INSERT INTO approvals VALUES ('alice','bob')")
	call(bob, "GET", "profiles/bob", "", nil, 200, nil)
	call(bob, "GET", "profiles/alice", "", nil, 404, nil)
	now = now.Add(time.Second)
	choose("", 204)
	choose("Late", 204)
	if got := feed(bob, 0); got.Pending != "Late" {
		t.Fatal(got)
	}
	b := upload(bob, 201)
	choose("Changed", 409)
	if b.Excuse != "Late" {
		t.Fatal(b)
	}
	exec("DELETE FROM excuses")
	if got := feed(bob, 1); got.Posts[0].Excuse != "Late" || len(got.Recent) != 0 || got.Pending != "" {
		t.Fatal(got)
	}
	call(alice, "DELETE", "photos/"+b.ID+"/excuse", "", nil, 404, nil)
	call(bob, "DELETE", "photos/"+b.ID+"/excuse", "", nil, 204, nil)
	if !b.Late {
		t.Fatal("late upload accepted as on time")
	}
	feed(bob, 1)
	call(bob, "GET", photo, "", nil, 404, nil)
	exec("INSERT INTO approvals VALUES ('bob','alice')")
	call(bob, "GET", "profiles/alice", "", nil, 200, nil)
	call(bob, "GET", "profiles/carol", "", nil, 404, nil)
	feed(bob, 2)
	call(bob, "GET", photo, "", nil, 200, nil)
	call(bob, "DELETE", "photos/"+a.ID, "", nil, 404, nil)
	exec("DELETE FROM approvals")
	call(bob, "GET", photo, "", nil, 404, nil)
	exec("UPDATE settings SET friends_only=false")
	call(bob, "GET", "profiles/alice", "", nil, 404, nil)
	call(bob, "GET", photo, "", nil, 200, nil)
	reactionBody, boundary := multipartPhotos(t, "reaction")
	var reaction Reply
	call(bob, "POST", "photos/"+a.ID+"/replies", "multipart/form-data; boundary="+boundary, reactionBody, 201, &reaction)
	call(alice, "GET", "replies/"+reaction.ID, "", nil, 200, nil)
	path := "photos/" + a.ID + "/realmoji/"
	call(bob, "PUT", path+"6", "", nil, 400, nil)
	call(erin, "PUT", path+"1", "", nil, 404, nil)
	call(bob, "PUT", path+"1", "", nil, 204, nil)
	checkRealMoji := func(want RealMoji) string {
		t.Helper()
		var replies []Reply
		call(alice, "GET", "photos/"+a.ID+"/replies", "", nil, 200, &replies)
		if len(replies) != 2 || replies[0] != reaction || replies[1].RealMoji == nil || *replies[1].RealMoji != want {
			t.Fatalf("expected photo comment and %+v, got %+v", want, replies)
		}
		if got := feed(bob, 2).Posts[0].MyRealMoji; got == nil || *got != want {
			t.Fatalf("expected viewer's RealMoji %+v, got %+v", want, got)
		}
		if feed(alice, 2).Posts[0].MyRealMoji != nil {
			t.Fatal("viewer received another member's RealMoji as their own")
		}
		return "replies/" + replies[1].ID
	}
	moji := checkRealMoji(RealMoji{Slot: 1, Emoji: "🙃"})
	call(alice, "GET", moji, "", nil, 404, nil)
	call(bob, "PUT", path+"2", "", nil, 204, nil)
	exec("UPDATE settings SET realmojis[2]='🫨'")
	if moji != checkRealMoji(RealMoji{Slot: 2, Emoji: "🫨"}) {
		t.Fatal("changing slots replaced the reply ID")
	}
	body, boundary := multipartPhotos(t, "reaction")
	var saved struct{ Selfie string }
	call(bob, "PUT", "realmojis/2", "multipart/form-data; boundary="+boundary, body, 201, &saved)
	checkRealMoji(RealMoji{Slot: 2, Emoji: "🫨", Selfie: saved.Selfie})
	call(alice, "GET", "realmojis/2", "", nil, 404, nil)
	call(alice, "GET", moji, "", nil, 200, nil)
	call(erin, "GET", moji, "", nil, 404, nil)
	call(bob, "DELETE", moji, "", nil, 204, nil)
	if feed(bob, 2).Posts[0].MyRealMoji != nil {
		t.Fatal("deleted RealMoji remained in the feed")
	}
	call(bob, "PUT", path+"2", "", nil, 204, nil)
	moji = checkRealMoji(RealMoji{Slot: 2, Emoji: "🫨", Selfie: saved.Selfie})
	call(bob, "DELETE", "photos/"+b.ID, "", nil, 204, nil)
	call(alice, "GET", moji, "", nil, 404, nil)
	call(bob, "GET", "realmojis/2", "", nil, 200, nil)
	call(alice, "GET", "replies/"+reaction.ID, "", nil, 404, nil)
	if _, err := os.Stat(filepath.Join(s.media, reaction.ID)); !os.IsNotExist(err) {
		t.Fatal("reaction remained after deleting the responder's post")
	}
	if _, err := os.Stat(filepath.Join(s.media, b.ID)); !os.IsNotExist(err) {
		t.Fatal("deleted media remains")
	}
	feed(bob, 0)
	call(bob, "GET", photo, "", nil, 404, nil)
	upload(bob, 201)
	now = time.Unix(u.Upcoming[0].Start, 0)
	choose("Past", 409)
	if err := s.schedule(ctx); err != nil {
		t.Fatal(err)
	}
	feed(bob, 0)
	upload(bob, 409)
	call(bob, "GET", photo, "", nil, 404, nil)
	call(alice, "GET", photo, "", nil, 200, nil)
	exec("UPDATE members SET suspended=true WHERE name='alice'")
	call(alice, "GET", photo, "", nil, 401, nil)
	exec("UPDATE members SET suspended=false WHERE name='alice'")
	call(alice, "GET", "updates", "", nil, 401, nil)
	now = now.Add(48 * time.Hour)
	if err := s.cleanup(ctx); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(filepath.Join(s.media, a.ID)); err != nil {
		t.Fatal("unlimited retention removed a post")
	}
	exec("UPDATE settings SET retention_days=1")
	if err := s.cleanup(ctx); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(filepath.Join(s.media, a.ID)); !os.IsNotExist(err) {
		t.Fatal("expired post remains")
	}
	call(bob, "DELETE", "session", "", nil, 204, nil)
	call(bob, "GET", "updates", "", nil, 401, nil)
}
