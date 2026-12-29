package main

import (
	"encoding/json"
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
	Start int64 `json:"start"`
	Post  Post  `json:"post"`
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
	rows, err := s.db.Query(r.Context(), `SELECT prompt,id::text,author,late FROM posts
 WHERE author=$1 AND prompt<$2 ORDER BY prompt DESC LIMIT 30`, member, before)
	if err != nil {
		return err
	}
	items, err := pgx.CollectRows(rows, func(row pgx.CollectableRow) (Memory, error) {
		var m Memory
		err := row.Scan(&m.Start, &m.Post.ID, &m.Post.Author, &m.Post.Late)
		return m, err
	})
	if err != nil {
		return err
	}
	return respond(w, 200, items)
}

type Profile struct {
	DisplayName string `json:"displayName"`
	Bio         string `json:"bio"`
}

func (s *server) profile(w http.ResponseWriter, r *http.Request, member string) error {
	var profile Profile
	err := s.db.QueryRow(r.Context(), `SELECT display_name,bio FROM members WHERE name=$1 AND NOT suspended
 AND NOT pending AND (name=$2 OR name IN (SELECT friend FROM mutual_friends($2)))`,
		r.PathValue("username"), member).Scan(&profile.DisplayName, &profile.Bio)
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
	var input struct{ DisplayName, Bio *string }
	err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 8192)).Decode(&input)
	if err != nil || input.DisplayName == nil || input.Bio == nil ||
		utf8.RuneCountInString(*input.DisplayName) > 60 || utf8.RuneCountInString(*input.Bio) > 300 ||
		strings.ContainsRune(*input.DisplayName+*input.Bio, 0) {
		return status(400)
	}
	_, err = s.db.Exec(r.Context(), "UPDATE members SET display_name=$1,bio=$2 WHERE name=$3", *input.DisplayName, *input.Bio, member)
	if err != nil {
		return err
	}
	w.WriteHeader(204)
	return nil
}
