//go:build integration

package main

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func adminBrowser(t *testing.T, s *server) func(string, url.Values, int) string {
	t.Helper()
	secret := strings.Repeat("x", 40)
	t.Setenv("ADMIN_TOKEN", secret)
	routes := s.routes()
	var cookie *http.Cookie
	visit := func(path string, form url.Values, want int) string {
		t.Helper()
		method := "GET"
		if form != nil {
			method = "POST"
		}
		req := httptest.NewRequest(method, "https://home.test"+path, strings.NewReader(form.Encode()))
		req.Header.Set("Origin", "https://home.test")
		req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		if cookie != nil {
			req.AddCookie(cookie)
		}
		res := httptest.NewRecorder()
		routes.ServeHTTP(res, req)
		if res.Code != want {
			t.Fatalf("%s %s: got %d, want %d", method, path, res.Code, want)
		}
		if cookies := res.Result().Cookies(); len(cookies) > 0 {
			cookie = cookies[0]
		}
		if res.Code == 303 {
			return res.Header().Get("Location")
		}
		return res.Body.String()
	}
	visit("/admin", url.Values{"action": {"login"}, "token": {secret}}, 303)
	return visit
}

func TestAdminPages(t *testing.T) {
	db := testDatabase(t)
	ctx := t.Context()
	s := &server{db: db, media: t.TempDir(), now: time.Now}
	if err := s.initializeSettings(ctx); err != nil {
		t.Fatal(err)
	}
	_, err := db.Exec(ctx, `
 INSERT INTO members(name,password_hash) SELECT 'member_'||n,'unused' FROM generate_series(100,125)n;
 INSERT INTO members(name,password_hash) VALUES ('another','unused');
 INSERT INTO prompts VALUES ('1970-01-01',10,130);
 INSERT INTO posts(author,prompt,late) SELECT name,10,false FROM members;`)
	if err != nil {
		t.Fatal(err)
	}
	visit := adminBrowser(t, s)
	overview := visit("/admin", nil, 200)
	if !strings.Contains(overview, "Members<strong>27</strong>") || strings.Contains(overview, "member_100") {
		t.Fatal("wrong overview")
	}
	first := visit("/admin?view=members&q=Member_", nil, 200)
	for _, want := range []string{"member_124", "members=2", "view=members"} {
		if !strings.Contains(first, want) {
			t.Fatalf("missing %q", want)
		}
	}
	if strings.Contains(first, "member_125") || strings.Contains(first, "another") {
		t.Fatal("unfiltered results")
	}
	second := visit("/admin?view=members&members=2&q=member_", nil, 200)
	if !strings.Contains(second, "member_125") || strings.Contains(second, "member_100") {
		t.Fatal("wrong second page")
	}
	target := visit("/admin?view=members&members=2&q=member_&other=discard", url.Values{"action": {"suspend"}, "name": {"member_125"}}, 303)
	if target != "/admin?members=2&q=member_&view=members" {
		t.Fatalf("lost filters %q", target)
	}
}

func TestAdminPendingPages(t *testing.T) {
	s := &server{db: testDatabase(t), media: t.TempDir(), now: time.Now}
	ctx := t.Context()
	if err := s.initializeSettings(ctx); err != nil {
		t.Fatal(err)
	}
	_, err := s.db.Exec(ctx, `
 INSERT INTO members(name,password_hash,pending) SELECT 'waiting_'||n,'unused',true FROM generate_series(100,126)n;
 INSERT INTO members(name,password_hash,pending) VALUES ('another','unused',true);`)
	if err != nil {
		t.Fatal(err)
	}
	visit := adminBrowser(t, s)
	first := visit("/admin?view=members&q=Waiting&members=2", nil, 200)
	if strings.Count(first, `value="accept"`) != 25 || !strings.Contains(first, "waiting_124") ||
		strings.Contains(first, "waiting_125") || strings.Contains(first, "another") ||
		!strings.Contains(first, `href="/admin?members=2&amp;pending=2&amp;q=Waiting&amp;view=members#pending">Next`) {
		t.Fatal("wrong first page of pending accounts")
	}
	const path = "/admin?members=2&pending=2&q=Waiting&view=members"
	second := visit(path, nil, 200)
	if strings.Count(second, `value="accept"`) != 2 || !strings.Contains(second, "waiting_125") ||
		!strings.Contains(second, "waiting_126") || strings.Contains(second, "pending=3") {
		t.Fatal("wrong second page of pending accounts")
	}
	for action, name := range map[string]string{"accept": "waiting_125", "decline": "waiting_126"} {
		if target := visit(path, url.Values{"action": {action}, "name": {name}}, 303); target != path {
			t.Fatalf("lost page after %s: %q", action, target)
		}
	}
	empty := visit(path, nil, 200)
	if strings.Contains(empty, `value="accept"`) ||
		!strings.Contains(empty, `href="/admin?members=2&amp;pending=1&amp;q=Waiting&amp;view=members#pending">← Previous`) {
		t.Fatal("cannot return from emptied page")
	}
	members := visit("/admin?view=members", nil, 200)
	if !strings.Contains(members, "waiting_125") || strings.Contains(members, "waiting_126") {
		t.Fatal("wrong accounts after approval and decline")
	}
}

func TestAdminModeratesIndividualReplies(t *testing.T) {
	db := testDatabase(t)
	ctx := t.Context()
	s := &server{db: db, media: t.TempDir(), now: time.Now}
	if err := s.initializeSettings(ctx); err != nil {
		t.Fatal(err)
	}
	_, err := db.Exec(ctx, `
 INSERT INTO members(name,password_hash) VALUES ('alice','unused'),('bob','unused');
 INSERT INTO prompts VALUES ('1970-01-01',10,130);
 INSERT INTO posts(author,prompt,late) SELECT name,10,false FROM members;`)
	if err != nil {
		t.Fatal(err)
	}
	add := func(body string) string {
		var id string
		if err := db.QueryRow(ctx, `INSERT INTO replies(parent,responder,body)
 SELECT p.id,a.id,$1 FROM posts p, posts a WHERE p.author='alice' AND a.author='bob' RETURNING id::text`, body).Scan(&id); err != nil {
			t.Fatal(err)
		}
		return id
	}
	comment, reaction := add("<b>hi</b>"), add("")
	dir := filepath.Join(s.media, reaction)
	if err := os.Mkdir(dir, 0700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "reaction"), []byte("jpeg"), 0600); err != nil {
		t.Fatal(err)
	}
	visit := adminBrowser(t, s)
	page := visit("/admin?view=moderation&q=bob", nil, 200)
	if !strings.Contains(page, "&lt;b&gt;hi&lt;/b&gt;") || !strings.Contains(page, "bob → alice") {
		t.Fatal("missing reply or unescaped text")
	}
	link := "/admin/photos/" + reaction + "/reaction"
	if visit(link, nil, 200) != "jpeg" {
		t.Fatal("reaction unavailable")
	}
	visit("/admin/photos/"+comment+"/reaction", nil, 404)
	remove := func(id string) {
		visit("/admin", url.Values{"action": {"delete-reply"}, "id": {id}}, 303)
	}
	remove(comment)
	visit(link, nil, 200)
	remove(reaction)
	visit(link, nil, 404)
	if _, err := os.Stat(dir); !os.IsNotExist(err) {
		t.Fatal("reaction file remains")
	}
	var count int
	if err := db.QueryRow(ctx, "SELECT count(*) FROM posts").Scan(&count); err != nil || count != 2 {
		t.Fatal("post removed with reply")
	}
}

func TestAdminExcuses(t *testing.T) {
	s := &server{db: testDatabase(t), media: t.TempDir(), now: time.Now}
	ctx := t.Context()
	if err := s.initializeSettings(ctx); err != nil {
		t.Fatal(err)
	}
	_, err := s.db.Exec(ctx, `
 INSERT INTO members(name,password_hash) VALUES ('alice','unused');
 INSERT INTO prompts VALUES ('1970-01-01',10,130);
 INSERT INTO posts(author,prompt,late,title,excuse) VALUES ('alice',10,true,'An evening','Late bus');`)
	if err != nil {
		t.Fatal(err)
	}
	visit := adminBrowser(t, s)
	const path = "/admin?view=moderation"
	if html := visit(path, nil, 200); !strings.Contains(html, "No excuses yet.") || !strings.Contains(html, `value="add-excuse">Add excuse`) {
		t.Fatal("empty catalog must allow adding an excuse")
	}
	add := url.Values{"action": {"add-excuse"}}
	for _, invalid := range []string{" ", "two\nlines", "bad\x00text", strings.Repeat("x", 37)} {
		add.Set("body", invalid)
		visit(path, add, 400)
	}
	add.Set("body", " Late bus ")
	visit(path, add, 303)
	visit(path, add, 409)
	res := httptest.NewRecorder()
	if err := s.catalog(res, httptest.NewRequest("GET", "/api/v1/excuses", nil), "alice"); err != nil {
		t.Fatal(err)
	}
	if strings.TrimSpace(res.Body.String()) != `["Late bus"]` {
		t.Fatalf("unexpected shared catalog: %s", res.Body)
	}
	var id, post string
	if err := s.db.QueryRow(ctx, "SELECT excuses.id::text, posts.id::text FROM excuses, posts").Scan(&id, &post); err != nil {
		t.Fatal(err)
	}
	form := url.Values{"action": {"edit-excuse"}, "id": {id}, "body": {strings.Repeat("x", 37)}}
	visit(path, form, 400)
	form.Set("body", "Train delay")
	visit(path, form, 303)
	if html := visit(path, nil, 200); !strings.Contains(html, "Train delay") || !strings.Contains(html, "Late bus") || !strings.Contains(html, "An evening") {
		t.Fatal("missing post or catalog entry")
	}
	visit(path, url.Values{"action": {"delete-excuse"}, "id": {id}}, 303)
	if html := visit(path, nil, 200); strings.Contains(html, "Train delay") || !strings.Contains(html, "Late bus") {
		t.Fatal("catalog deletion changed published text")
	}
	visit(path, url.Values{"action": {"clear-excuse"}, "id": {post}}, 303)
	if html := visit(path, nil, 200); strings.Contains(html, "Late bus") || !strings.Contains(html, "An evening") {
		t.Fatal("removing published excuse should preserve post")
	}
}

func TestAdminRealMoji(t *testing.T) {
	s := &server{db: testDatabase(t), media: t.TempDir(), now: time.Now}
	ctx := t.Context()
	if err := s.initializeSettings(ctx); err != nil {
		t.Fatal(err)
	}
	_, err := s.db.Exec(ctx, `
 INSERT INTO members(name,password_hash) VALUES ('alice','unused');
 INSERT INTO prompts VALUES ('1970-01-01',10,130);
 INSERT INTO posts(author,prompt,late) VALUES ('alice',10,false);
 INSERT INTO replies(parent,responder,slot,body) SELECT id,id,2,'' FROM posts;`)
	if err != nil {
		t.Fatal(err)
	}
	visit := adminBrowser(t, s)
	const path = "/admin?view=moderation"
	if !strings.Contains(visit(path, nil, 200), "😏") {
		t.Fatal("missing initial emoji")
	}
	form := url.Values{"action": {"realmojis"}, "emoji": {"🫠", "🫨", "🫥", "🫣", "🥸"}}
	visit("/admin", form, 303)
	for _, invalid := range []string{"abc", "🫨🫨", ""} {
		form["emoji"][1] = invalid
		visit("/admin", form, 400)
	}
	form["emoji"] = form["emoji"][:4]
	visit("/admin", form, 400)
	if !strings.Contains(visit(path, nil, 200), "🫨") {
		t.Fatal("existing reaction did not follow slot")
	}
	var id string
	if err := s.db.QueryRow(ctx, `INSERT INTO selfies VALUES ('alice',2,gen_random_uuid()) RETURNING id::text`).Scan(&id); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(visit(path, nil, 200), "/admin/photos/"+id+"/reaction") {
		t.Fatal("existing reaction did not follow selfie")
	}
}
