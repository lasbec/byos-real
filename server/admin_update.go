package main

import (
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"strconv"
	"time"
)

func (s *server) mountUpdates(mux *http.ServeMux, admin *adminSession) {
	socket := os.Getenv("UPDATE_SOCKET")
	if socket == "" {
		return
	}
	mux.HandleFunc("GET /admin/updates.js", func(w http.ResponseWriter, r *http.Request) {
		http.ServeFileFS(w, r, assets, "admin/updates.js")
	})
	mux.Handle("/admin/update", http.NewCrossOriginProtection().Handler(s.handle(func(w http.ResponseWriter, r *http.Request, _ string) error {
		if !admin.authenticated(r) {
			return status(401)
		}
		command := "status"
		switch r.Method {
		case "GET":
		case "POST":
			if r.Header.Get("Origin") != "https://"+r.Host {
				return status(403)
			}
			r.Body = http.MaxBytesReader(w, r.Body, 256)
			if err := r.ParseForm(); err != nil {
				return status(400)
			}
			switch r.PostForm.Get("action") {
			case "check":
				command = "check"
			case "install":
				n, err := strconv.ParseUint(r.PostForm.Get("build"), 10, 50)
				if err != nil || n == 0 {
					return status(400)
				}
				command = fmt.Sprintf("install %d", n)
			default:
				return status(400)
			}
		default:
			return status(405)
		}
		conn, err := net.DialTimeout("unix", socket, 2*time.Second)
		if err != nil {
			return status(503)
		}
		defer conn.Close()
		conn.SetDeadline(time.Now().Add(50 * time.Second))
		if _, err = fmt.Fprintln(conn, command); err != nil {
			return status(503)
		}
		var state json.RawMessage
		if json.NewDecoder(io.LimitReader(conn, 16384)).Decode(&state) != nil {
			return status(503)
		}
		if err := respond(w, 200, state); err != nil {
			return err
		}
		return http.NewResponseController(w).Flush()
	}, false)))
}
