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
		body := fmt.Sprintf(`{"username":"%s","password":"test password","invitation":"%s"}`, user, code)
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
