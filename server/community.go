package main

import (
	"errors"
	"math"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"unicode/utf8"

	"github.com/jackc/pgx/v5"
)

var username = regexp.MustCompile("^[a-zA-Z0-9_-]{1,40}$")

type Relationship struct {
	Username string `json:"username"`
	State    string `json:"state"`
}

func (s *server) friends(w http.ResponseWriter, r *http.Request, member string) error {
	rows, err := s.db.Query(r.Context(), `
 SELECT name, CASE
 WHEN sent.member IS NULL THEN 'incoming'
 WHEN received.member IS NULL THEN 'outgoing'
 ELSE 'friends' END
 FROM members
 LEFT JOIN approvals sent ON sent.member=$1 AND sent.friend=name
 LEFT JOIN approvals received ON received.member=name AND received.friend=$1
 WHERE NOT suspended AND (sent.member IS NOT NULL OR received.member IS NOT NULL)
 ORDER BY name`, member)
	if err != nil {
		return err
	}
	friendships, err := pgx.CollectRows(rows, pgx.RowToStructByPos[Relationship])
	if err != nil {
		return err
	}
	return respond(w, 200, friendships)
}

func (s *server) approve(w http.ResponseWriter, r *http.Request, member string) error {
	friend := r.PathValue("username")
	if !username.MatchString(friend) || member == friend {
		return status(400)
	}
	tag, err := s.db.Exec(r.Context(), `
 INSERT INTO approvals(member,friend)
 SELECT $1,name FROM members WHERE name=$2 AND NOT suspended AND NOT pending
 ON CONFLICT(member,friend) DO UPDATE SET friend=excluded.friend`, member, friend)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return status(404)
	}
	w.WriteHeader(204)
	return nil
}

func (s *server) removeFriend(w http.ResponseWriter, r *http.Request, member string) error {
	_, err := s.db.Exec(r.Context(), `DELETE FROM approvals WHERE
 (member=$1 AND friend=$2) OR (member=$2 AND friend=$1)`, member, r.PathValue("username"))
	if err != nil {
		return err
	}
	w.WriteHeader(204)
	return nil
}

type Memory struct {
	Date  string `json:"date"`
	Start int64  `json:"start"`
	Post  Post   `json:"post"`
}

func (s *server) memories(w http.ResponseWriter, r *http.Request, member string) error {
	before := int64(math.MaxInt64)
	if value := r.URL.Query().Get("before"); value != "" {
		var err error
		before, err = strconv.ParseInt(value, 10, 64)
		if err != nil {
			return status(400)
		}
	}
	rows, err := s.db.Query(r.Context(), `SELECT to_char(day,'YYYY-MM-DD'),prompt,id::text,author,late,title,excuse,captured_at,locality
 FROM posts JOIN prompts ON start_at=prompt
 WHERE author=$1 AND prompt<$2 ORDER BY prompt DESC LIMIT 30`, member, before)
	if err != nil {
		return err
	}
	items, err := pgx.CollectRows(rows, func(row pgx.CollectableRow) (Memory, error) {
		var m Memory
		err := row.Scan(&m.Date, &m.Start, &m.Post.ID, &m.Post.Author, &m.Post.Late, &m.Post.Title, &m.Post.Excuse, &m.Post.CapturedAt, &m.Post.Locality)
		return m, err
	})
	if err != nil {
		return err
	}
	return respond(w, 200, items)
}

type Profile struct {
	ShareLocality *bool  `json:"shareLocality,omitempty"`
	DisplayName   string `json:"displayName"`
	Bio           string `json:"bio"`
	FirstCamera   string `json:"firstCamera"`
}

func (s *server) profile(w http.ResponseWriter, r *http.Request, member string) error {
	var profile Profile
	err := s.db.QueryRow(r.Context(), `SELECT display_name,bio,first_camera,CASE WHEN name=$2 THEN share_locality END FROM members WHERE name=$1 AND NOT suspended
 AND NOT pending AND (name=$2 OR name IN (SELECT friend FROM mutual_friends($2)))`,
		r.PathValue("username"), member).Scan(&profile.DisplayName, &profile.Bio, &profile.FirstCamera, &profile.ShareLocality)
	if errors.Is(err, pgx.ErrNoRows) {
		return status(404)
	}
	if err != nil {
		return err
	}
	return respond(w, 200, profile)
}

func (s *server) editProfile(w http.ResponseWriter, r *http.Request, member string) error {
	if member != r.PathValue("username") {
		return status(404)
	}
	var input struct {
		ShareLocality    *bool
		DisplayName, Bio *string
		FirstCamera      string
	}
	if err := readJSON(w, r, 8192, &input); err != nil || input.DisplayName == nil || input.Bio == nil {
		return status(400)
	}
	profile := Profile{input.ShareLocality, *input.DisplayName, *input.Bio, input.FirstCamera}
	if !profile.valid() {
		return status(400)
	}
	_, err := s.db.Exec(r.Context(), "UPDATE members SET display_name=$1,bio=$2,first_camera=$3,share_locality=$4 WHERE name=$5",
		profile.DisplayName, profile.Bio, profile.FirstCamera, profile.ShareLocality, member)
	if err != nil {
		return err
	}
	w.WriteHeader(204)
	return nil
}

func (p *Profile) valid() bool {
	if p.FirstCamera == "" {
		p.FirstCamera = "front"
	}
	return p.ShareLocality != nil && (p.FirstCamera == "front" || p.FirstCamera == "rear") &&
		utf8.RuneCountInString(p.DisplayName) <= 60 && utf8.RuneCountInString(p.Bio) <= 300 &&
		!strings.ContainsRune(p.DisplayName+p.Bio, 0)
}

type Person struct {
	Username    string `json:"username"`
	DisplayName string `json:"displayName"`
}

func (s *server) search(w http.ResponseWriter, r *http.Request, member string) error {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	if utf8.RuneCountInString(q) < 2 || !utf8.ValidString(q) || strings.ContainsRune(q, 0) {
		return status(400)
	}
	rows, err := s.db.Query(r.Context(), `SELECT name,display_name FROM members
 WHERE NOT pending AND NOT suspended AND name<>$1
 AND (strpos(lower(name),lower($2))>0 OR strpos(lower(display_name),lower($2))>0)
 ORDER BY lower(name)=lower($2) DESC,name=$2 DESC,name`, member, q)
	if err != nil {
		return err
	}
	matches, err := pgx.CollectRows(rows, pgx.RowToStructByPos[Person])
	if err != nil {
		return err
	}
	return respond(w, 200, matches)
}
