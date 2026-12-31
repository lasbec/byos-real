package main

import (
	"encoding/json"
	"net/http/httptest"
	"testing"
)

func TestPublicDiscovery(t *testing.T) {
	rec := httptest.NewRecorder()
	(&server{}).routes().ServeHTTP(rec, httptest.NewRequest("GET", "/api", nil))
	var result struct {
		Versions []int `json:"apiVersions"`
	}
	if rec.Code != 200 || json.Unmarshal(rec.Body.Bytes(), &result) != nil ||
		len(result.Versions) != 1 || result.Versions[0] != 1 {
		t.Fatalf("discovery: %d %s", rec.Code, rec.Body.String())
	}
}
