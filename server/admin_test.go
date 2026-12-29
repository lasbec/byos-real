package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"

	"github.com/forPelevin/gomoji"
)

func TestAdminAccess(t *testing.T) {
	token := strings.Repeat("x", 40)
	t.Setenv("ADMIN_TOKEN", token)
	s := &server{now: time.Now}
	handler := s.routes()
	post := func(origin, action, key string, cookie *http.Cookie, expected int) *httptest.ResponseRecorder {
		t.Helper()
		form := url.Values{"action": {action}, "token": {key}}
		r := httptest.NewRequest("POST", "https://home.test/admin", strings.NewReader(form.Encode()))
		r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		r.Header.Set("Origin", origin)
		if cookie != nil {
			r.AddCookie(cookie)
		}
		res := httptest.NewRecorder()
		handler.ServeHTTP(res, r)
		if res.Code != expected {
			t.Fatalf("%s: got %d, want %d", action, res.Code, expected)
		}
		return res
	}
	const home = "https://home.test"
	post(home, "login", "wrong", nil, 401)
	post(home, "suspend", "", nil, 303)
	r := httptest.NewRequest("GET", home+"/admin/photos/id/front", nil)
	res := httptest.NewRecorder()
	handler.ServeHTTP(res, r)
	if res.Code != 401 {
		t.Fatal("unprotected moderation photo")
	}
	catalog := httptest.NewRequest("GET", home+"/admin/emojis", nil)
	res = httptest.NewRecorder()
	handler.ServeHTTP(res, catalog)
	if res.Code != 401 {
		t.Fatal("unprotected emoji catalog")
	}
	cookie := post(home, "login", token, nil, 303).Result().Cookies()[0]
	if !cookie.Secure || !cookie.HttpOnly || cookie.SameSite != http.SameSiteStrictMode {
		t.Fatal("unsafe cookie")
	}
	catalog.AddCookie(cookie)
	res = httptest.NewRecorder()
	handler.ServeHTTP(res, catalog)
	var names map[string]string
	if err := json.Unmarshal(res.Body.Bytes(), &names); err != nil {
		t.Fatal(err)
	}
	emojis := gomoji.AllEmojis()
	if len(names) != len(emojis) {
		t.Fatalf("got %d emojis, want %d", len(names), len(emojis))
	}
	for _, emoji := range emojis {
		if names[emoji.Character] == "" {
			t.Fatalf("missing name for %q", emoji.Character)
		}
	}
	post("https://remote.test", "suspend", "", cookie, 403)
	post(home, "logout", "", cookie, 303)
	post(home, "suspend", "", cookie, 303)
}

func TestMediaSpaceWarning(t *testing.T) {
	const gib = 1 << 30
	if !lowSpace(gib-1, 4*gib) || !lowSpace(2*gib, 100*gib) || lowSpace(5*gib, 100*gib) {
		t.Fatal("warn below one GiB or five percent available")
	}
}
