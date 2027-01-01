package main

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"io"
	"log"
	"mime"
	"net/http"
	"strings"
	"unicode/utf8"

	"github.com/jackc/pgx/v5"
	"golang.org/x/crypto/bcrypt"
)

type endpoint func(http.ResponseWriter, *http.Request, string) error
type status int

func (s status) Error() string { return http.StatusText(int(s)) }

func (s *server) routes() http.Handler {
	mux := http.NewServeMux()
	s.mountAdmin(mux)
	mux.HandleFunc("GET /api/v1/realmojis", s.handle(s.realMojis, true))
	mux.HandleFunc("GET /api/v1/realmojis/{slot}", s.handle(s.selfie, true))
	mux.HandleFunc("PUT /api/v1/realmojis/{slot}", s.handle(s.selfie, true))
	mux.HandleFunc("DELETE /api/v1/realmojis/{slot}", s.handle(s.selfie, true))
	mux.HandleFunc("PUT /api/v1/photos/{id}/realmoji/{slot}", s.handle(s.setRealMoji, true))
	mux.HandleFunc("GET /api/v1/invitations", s.handle(s.inviteAccess, true))
	mux.HandleFunc("POST /api/v1/invitations", s.handle(s.createInvite, true))
	mux.HandleFunc("DELETE /api/v1/invitations/{invitation}", s.handle(s.revokeInvite, true))
	mux.HandleFunc("GET /api/v1/profiles/{username}", s.handle(s.profile, true))
	mux.HandleFunc("PUT /api/v1/profiles/{username}", s.handle(s.editProfile, true))
	mux.HandleFunc("GET /api/v1/photos/{id}/replies", s.handle(s.replies, true))
	mux.HandleFunc("POST /api/v1/photos/{id}/replies", s.handle(s.reply, true))
	mux.HandleFunc("GET /api/v1/replies/{replyId}", s.handle(s.reaction, true))
	mux.HandleFunc("DELETE /api/v1/replies/{replyId}", s.handle(s.deleteReply, true))
	mux.HandleFunc("GET /api", s.handle(discover, false))
	mux.HandleFunc("GET /api/v1/server", s.handle(s.info, false))
	mux.HandleFunc("POST /api/v1/registrations", s.handle(s.register, false))
	mux.HandleFunc("GET /api/v1/people", s.handle(s.search, true))
	mux.HandleFunc("GET /api/v1/friends", s.handle(s.friends, true))
	mux.HandleFunc("PUT /api/v1/friends/{username}", s.handle(s.approve, true))
	mux.HandleFunc("DELETE /api/v1/friends/{username}", s.handle(s.removeFriend, true))
	mux.HandleFunc("GET /api/v1/memories", s.handle(s.memories, true))
	mux.HandleFunc("GET /api/v1/memories/{selection}", s.handle(s.exportMemories, true))
	mux.HandleFunc("POST /api/v1/session", s.handle(s.signIn, false))
	mux.HandleFunc("DELETE /api/v1/session", s.handle(s.signOut, true))
	mux.HandleFunc("GET /api/v1/updates", s.handle(s.updates, true))
	mux.HandleFunc("POST /api/v1/posts/{prompt}", s.handle(s.publish, true))
	mux.HandleFunc("GET /api/v1/photos/{id}/{camera}", s.handle(s.photo, true))
	mux.HandleFunc("PUT /api/v1/photos/{id}/title", s.handle(s.editTitle, true))
	mux.HandleFunc("GET /api/v1/excuses", s.handle(s.catalog, true))
	mux.HandleFunc("PUT /api/v1/excuses/{prompt}", s.handle(s.chooseExcuse, true))
	mux.HandleFunc("DELETE /api/v1/photos/{id}/excuse", s.handle(s.removeExcuse, true))
	mux.HandleFunc("DELETE /api/v1/photos/{id}", s.handle(s.deletePost, true))
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "private, no-store")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		mux.ServeHTTP(w, r)
	})
}

func discover(w http.ResponseWriter, _ *http.Request, _ string) error {
	return respond(w, 200, map[string]any{
		"serverVersion": version,
		"apiVersions":   []int{1},
		"capabilities":  []string{"todayReactions"},
	})
}

func readJSON(w http.ResponseWriter, r *http.Request, limit int64, dst any) error {
	mediaType, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || mediaType != "application/json" {
		return status(400)
	}
	data, err := io.ReadAll(http.MaxBytesReader(w, r.Body, limit))
	if err != nil || !utf8.Valid(data) || json.Unmarshal(data, dst) != nil {
		return status(400)
	}
	return nil
}

func respond(w http.ResponseWriter, code int, v any) error {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	return json.NewEncoder(w).Encode(v)
}

func (s *server) handle(fn endpoint, auth bool) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		var member string
		var err error
		if auth {
			member, err = s.authenticate(r)
		}
		if err == nil {
			err = fn(w, r, member)
		}
		if err == nil {
			return
		}
		var code status
		if !errors.As(err, &code) {
			log.Print(err)
			code = 500
		}
		w.WriteHeader(int(code))
	}
}

func digest(token string) []byte {
	hash := sha256.Sum256([]byte(token))
	return hash[:]
}

func (s *server) authenticate(r *http.Request) (string, error) {
	token, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	if !ok || token == "" {
		return "", status(401)
	}
	var member string
	err := s.db.QueryRow(r.Context(), `SELECT name FROM sessions JOIN members ON name=member
 WHERE digest=$1 AND expires>now() AND NOT suspended AND NOT pending`, digest(token)).Scan(&member)
	if errors.Is(err, pgx.ErrNoRows) {
		return "", status(401)
	}
	return member, err
}

func (s *server) signIn(w http.ResponseWriter, r *http.Request, _ string) error {
	var credentials struct{ Username, Password string }
	err := readJSON(w, r, 4096, &credentials)
	if err != nil || !username.MatchString(credentials.Username) || credentials.Password == "" {
		return status(400)
	}
	var hash string
	ctx := r.Context()
	err = s.db.QueryRow(ctx, "SELECT password_hash FROM members WHERE name=$1 AND NOT suspended AND NOT pending", credentials.Username).Scan(&hash)
	if errors.Is(err, pgx.ErrNoRows) {
		return status(401)
	}
	if err != nil {
		return err
	}
	if len(credentials.Password) > 72 || bcrypt.CompareHashAndPassword([]byte(hash), []byte(credentials.Password)) != nil {
		return status(401)
	}
	token := rand.Text() + rand.Text()
	tag, err := s.db.Exec(ctx, `INSERT INTO sessions(digest,member)
 SELECT $1,name FROM members WHERE name=$2 AND password_hash=$3 AND NOT suspended AND NOT pending FOR UPDATE`, digest(token), credentials.Username, hash)
	if err != nil {
		return err
	}
	if tag.RowsAffected() != 1 {
		return status(401)
	}
	return respond(w, 200, map[string]string{"token": token})
}

func (s *server) signOut(w http.ResponseWriter, r *http.Request, _ string) error {
	_, err := s.db.Exec(r.Context(), "DELETE FROM sessions WHERE digest=$1", tokenDigest(r))
	if err != nil {
		return err
	}
	w.WriteHeader(204)
	return nil
}

func tokenDigest(r *http.Request) []byte {
	return digest(strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer "))
}
