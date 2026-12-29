package main

import (
	"net/http/httptest"
	"testing"
)

func TestUpdatesValidator(t *testing.T) {
	snapshot := Updates{Current: Prompt{10, 130}, Upcoming: []Prompt{{200, 320}}, Posts: []Post{}}
	refresh := func(validator string, want int) string {
		t.Helper()
		req := httptest.NewRequest("GET", "/api/v1/updates", nil)
		req.Header.Set("If-None-Match", validator)
		res := httptest.NewRecorder()
		if err := writeUpdates(res, req, snapshot); err != nil {
			t.Fatal(err)
		}
		tag := res.Header().Get("ETag")
		if res.Code != want || tag == "" || (res.Body.Len() == 0) != (want == 304) {
			t.Fatalf("got %d, ETag %q and %d bytes, want %d", res.Code, tag, res.Body.Len(), want)
		}
		return tag
	}
	first := refresh("", 200)
	if refresh(`"old", W/`+first, 304) != first {
		t.Fatal("validator changed")
	}
	snapshot.Upcoming[0].Deadline++
	second := refresh(first, 200)
	snapshot.Posts = []Post{{ID: "post", Author: "alice"}}
	snapshot.Unlocked = true
	third := refresh(second, 200)
	snapshot.Posts = []Post{}
	snapshot.Unlocked = false
	refresh(third, 200)
}
