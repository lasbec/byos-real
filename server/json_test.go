package main

import (
	"net/http/httptest"
	"strings"
	"testing"
)

func TestRejectMalformedJSONBeforeAccountChanges(t *testing.T) {
	api := (&server{}).routes()
	const account = `{"username":"alice","password":"correct horse"}`
	for _, path := range []string{"registrations", "session"} {
		for _, tc := range []struct{ kind, body string }{
			{"text/plain", account},
			{"application/json", account + " {}"},
			{"application/json", account + strings.Repeat(" ", 4096)},
			{"application/json", `{"password":"correct horse"}`},
			{"application/json", strings.Replace(account, "horse", "horse\xff", 1)},
		} {
			req := httptest.NewRequest("POST", "/api/v1/"+path, strings.NewReader(tc.body))
			req.Header.Set("Content-Type", tc.kind)
			res := httptest.NewRecorder()
			api.ServeHTTP(res, req)
			if res.Code != 400 {
				t.Errorf("%s returned %d for invalid %s", path, res.Code, tc.kind)
			}
		}
	}
}
