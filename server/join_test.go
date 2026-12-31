package main

import (
	"net/http/httptest"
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
	for _, asset := range []string{
		"logo-icon.svg", "logo-standard.svg", "style.css",
		"noto/NotoSerif-Regular.woff2", "noto/NotoSerif-BoldItalic.woff2", "noto/OFL.txt",
	} {
		res := httptest.NewRecorder()
		handler.ServeHTTP(res, httptest.NewRequest("GET", "https://home.test/admin/"+asset, nil))
		if res.Code != 200 || res.Body.Len() == 0 {
			t.Errorf("missing invitation asset %s: %d", asset, res.Code)
		}
	}
}
