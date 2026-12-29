package main

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"
)

func TestExpiredAdminSession(t *testing.T) {
	token := strings.Repeat("x", 40)
	t.Setenv("ADMIN_TOKEN", token)
	now := time.Now()
	s := &server{now: func() time.Time { return now }}
	handler := s.routes()
	var cookie *http.Cookie
	request := func(path, action string, hx bool, want int) *httptest.ResponseRecorder {
		t.Helper()
		method := "GET"
		if action != "" {
			method = "POST"
		}
		form := url.Values{"action": {action}, "token": {token}}
		r := httptest.NewRequest(method, "https://home.test"+path, strings.NewReader(form.Encode()))
		r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		r.Header.Set("Origin", "https://home.test")
		if hx {
			r.Header.Set("HX-Request", "true")
		}
		if cookie != nil {
			r.AddCookie(cookie)
		}
		res := httptest.NewRecorder()
		handler.ServeHTTP(res, r)
		if res.Code != want {
			t.Fatalf("%s %s: got %d, want %d", method, path, res.Code, want)
		}
		if cookies := res.Result().Cookies(); len(cookies) > 0 {
			cookie = cookies[0]
			if cookie.MaxAge < 0 {
				cookie = nil
			}
		}
		return res
	}
	if strings.Contains(request("/admin", "", false, 200).Body.String(), "Session expired") {
		t.Fatal("unexpected warning before ordinary login")
	}
	login := request("/admin?next=//other.test", "login", false, 303)
	if login.Header().Get("Location") != "/admin" || cookie.MaxAge != 0 {
		t.Fatal("unexpected redirect or cookie lifetime")
	}
	for _, tc := range []struct {
		action string
		hx     bool
		want   int
		header string
	}{
		{"", false, 303, "Location"},
		{"create", false, 303, "Location"},
		{"suspend", true, 204, "HX-Redirect"},
	} {
		now = now.Add(time.Hour)
		res := request("/admin?view=members&members=3&q=ann&next=https://other.test", tc.action, tc.hx, tc.want)
		path := res.Header().Get(tc.header)
		if path != "/admin?expired=1&members=3&q=ann&view=members" || cookie != nil {
			t.Fatalf("unexpected expiry response %v", res.Header())
		}
		if !strings.Contains(request(path, "", false, 200).Body.String(), "Session expired") {
			t.Fatal("missing expiry notice")
		}
		if got := request(path, "login", false, 303).Header().Get("Location"); got != "/admin?members=3&q=ann&view=members" {
			t.Fatalf("wrong page after sign-in %q", got)
		}
	}
}
