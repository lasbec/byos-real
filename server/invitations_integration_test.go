//go:build integration

package main

import (
	"fmt"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"
)

func TestInvitationLimits(t *testing.T) {
	s := &server{db: testDatabase(t), media: t.TempDir(), now: time.Now}
	ctx := t.Context()
	if err := s.initializeSettings(ctx); err != nil {
		t.Fatal(err)
	}
	visit := adminBrowser(t, s)
	const page = "/admin?view=members"
	create := func(days, uses string, want int) {
		t.Helper()
		visit(page, url.Values{"action": {"invite"}, "days": {days}, "maxUses": {uses}}, want)
	}
	create("-1", "1", 400)
	create("0", "2", 303)
	var code string
	if err := s.db.QueryRow(ctx, "SELECT code FROM invitations WHERE expires IS NULL AND max_uses=2").Scan(&code); err != nil {
		t.Fatal(err)
	}
	api := s.routes()
	register := func(user, code string) int {
		body := fmt.Sprintf(`{"username":"%s","password":"test password","invitation":"%s","shareLocality":false}`, user, code)
		req := httptest.NewRequest("POST", "/api/v1/registrations", strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		res := httptest.NewRecorder()
		api.ServeHTTP(res, req)
		return res.Code
	}
	results := make(chan int, 8)
	for i := range cap(results) {
		go func() { results <- register(fmt.Sprintf("member%d", i), code) }()
	}
	counts := map[int]int{}
	for range cap(results) {
		counts[<-results]++
	}
	if counts[201] != 2 || counts[403] != 6 {
		t.Fatalf("unexpected registration results %v", counts)
	}
	create("7", "0", 303)
	if err := s.db.QueryRow(ctx, "SELECT code FROM invitations WHERE expires>now() AND max_uses=0").Scan(&code); err != nil {
		t.Fatal(err)
	}
	visit(page, url.Values{"action": {"revoke"}, "code": {code}}, 303)
	if register("denied", code) != 403 {
		t.Fatal("revoked code accepted")
	}
	if _, err := s.db.Exec(ctx, "INSERT INTO invitations(code,expires) VALUES ('old',now())"); err != nil {
		t.Fatal(err)
	}
	if register("denied", "old") != 403 {
		t.Fatal("expired code accepted")
	}
	html := visit(page, nil, 200)
	for _, text := range []string{"expired", "revoked", "exhausted", "2 registered", "0 remaining", "Never", "Unlimited"} {
		if !strings.Contains(html, text) {
			t.Fatalf("missing %q", text)
		}
	}
}

func TestInvitationRights(t *testing.T) {
	s := &server{db: testDatabase(t), media: t.TempDir(), now: time.Now}
	ctx := t.Context()
	if err := s.initializeSettings(ctx); err != nil {
		t.Fatal(err)
	}
	if _, err := s.db.Exec(ctx, "INSERT INTO members(name,password_hash,invitation_right) VALUES ('alice','unused','extended')"); err != nil {
		t.Fatal(err)
	}
	create := func(days, uses int, grant string, want error) {
		t.Helper()
		if err := s.issueInvite(ctx, "alice", inviteOptions{Days: days, MaxUses: uses, Grant: grant}); err != want {
			t.Fatalf("got %v want %v", err, want)
		}
	}
	create(7, 1, "none", nil)
	create(7, 1, "invitation", nil)
	create(0, 1, "none", nil)
	create(7, 0, "none", nil)
	create(8, 1, "none", nil)
	create(1, 2, "none", nil)
	count := func(want int) {
		t.Helper()
		var got int
		if err := s.db.QueryRow(ctx, "SELECT count(*) FROM invitations WHERE NOT revoked").Scan(&got); err != nil || got != want {
			t.Fatalf("got %d want %d: %v", got, want, err)
		}
	}
	count(6)
	visit := adminBrowser(t, s)
	set := func(right string) {
		visit("/admin?view=members", url.Values{"action": {"member-right"}, "name": {"alice"}, "grant": {right}}, 303)
	}
	set("invitation")
	count(1)
	create(0, 1, "none", status(403))
	create(7, 1, "extended", status(403))
	create(7, 2, "none", status(403))
	create(8, 1, "none", status(403))
	visit("/admin", url.Values{"action": {"invite-caps"}, "days": {"8"}, "maxUses": {"2"}}, 303)
	create(8, 2, "none", nil)
	count(2)
	set("none")
	count(0)
	create(1, 1, "none", status(403))
}
