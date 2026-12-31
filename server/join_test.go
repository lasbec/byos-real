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
		`href="https://github.com/lasbec/byos-real/releases/latest/download/byos-real.apk"`,
		"Download Android APK", "Open in ByosReal", `src="/join.js"`,
	} {
		if !strings.Contains(res.Body.String(), want) {
			t.Errorf("missing %q", want)
		}
	}
}
