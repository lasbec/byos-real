package main

import (
	"net/http/httptest"
	"os"
	"strings"
	"testing"
)

func TestPublicInvitationPage(t *testing.T) {
	t.Setenv("ADMIN_TOKEN", "")
	handler := (&server{}).routes()
	res := httptest.NewRecorder()
	handler.ServeHTTP(res, httptest.NewRequest("GET", "https://home.test/join", nil))
	if res.Code != 200 || res.Header().Get("Referrer-Policy") != "no-referrer" {
		t.Fatalf("invitation page: %d %v", res.Code, res.Header())
	}
	for _, want := range []string{
		`alt="Hunlov"`, `href="/admin/logo-icon.svg"`,
		`href="https://github.com/lasbec/byos-real/releases/latest/download/byos-real.apk"`,
		"Download Android APK", "Open in Hunlov", `src="/join.js"`,
	} {
		if !strings.Contains(res.Body.String(), want) {
			t.Errorf("missing %q", want)
		}
	}
	files := []string{"logo-icon.svg", "logo-standard.svg", "style.css"}
	if _, err := os.Stat("admin/fonts/FFL.txt"); err == nil {
		files = append(files, "fonts/Recia-Regular.ttf", "fonts/Erode-Semibold.ttf", "fonts/FFL.txt")
	}
	for _, asset := range files {
		res := httptest.NewRecorder()
		handler.ServeHTTP(res, httptest.NewRequest("GET", "https://home.test/admin/"+asset, nil))
		if res.Code != 200 || res.Body.Len() == 0 {
			t.Errorf("missing invitation asset %s: %d", asset, res.Code)
		}
	}
}
