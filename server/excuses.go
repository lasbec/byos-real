package main

import (
	"net/http"
	"strconv"
	"strings"
	"unicode/utf8"

	"github.com/jackc/pgx/v5"
)

func (s *server) catalog(w http.ResponseWriter, r *http.Request, member string) error {
	rows, err := s.db.Query(r.Context(), "SELECT body FROM excuses ORDER BY body")
	if err != nil {
		return err
	}
	items, err := pgx.CollectRows(rows, pgx.RowTo[string])
	if err != nil {
		return err
	}
	return respond(w, 200, items)
}

func (s *server) chooseExcuse(w http.ResponseWriter, r *http.Request, member string) error {
	var input struct{ Text *string }
	if readJSON(w, r, 1024, &input) != nil || input.Text == nil || utf8.RuneCountInString(*input.Text) > 36 || strings.ContainsRune(*input.Text, 0) {
		return status(400)
	}
	body := strings.TrimSpace(*input.Text)
	ctx := r.Context()
	err := pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		var posted bool
		if err := tx.QueryRow(ctx, "SELECT name FROM members WHERE name=$1 FOR UPDATE", member).Scan(&member); err != nil {
			return err
		}
		now := s.now()
		p, err := currentPrompt(ctx, tx, now)
		if err != nil {
			return err
		}
		if strconv.FormatInt(p.Start, 10) != r.PathValue("prompt") || now.Unix() >= p.Deadline {
			return status(409)
		}
		if err = tx.QueryRow(ctx, "SELECT EXISTS(SELECT FROM posts WHERE author=$1 AND prompt=$2)", member, p.Start).Scan(&posted); err != nil {
			return err
		}
		if posted {
			return status(409)
		}
		if body == "" {
			_, err = tx.Exec(ctx, "DELETE FROM pending_excuses WHERE member=$1", member)
			return err
		}
		var id string
		if err = tx.QueryRow(ctx, `INSERT INTO excuses(body) VALUES ($1) ON CONFLICT(body)
 DO UPDATE SET body=excluded.body RETURNING id::text`, body).Scan(&id); err != nil {
			return err
		}
		if _, err = tx.Exec(ctx, `INSERT INTO recent_excuses(member,excuse) VALUES ($1,$2)
 ON CONFLICT(member,excuse) DO UPDATE SET chosen=clock_timestamp()`, member, id); err != nil {
			return err
		}
		if _, err = tx.Exec(ctx, `DELETE FROM recent_excuses WHERE member=$1 AND excuse IN
 (SELECT excuse FROM recent_excuses WHERE member=$1 ORDER BY chosen DESC OFFSET 3)`, member); err != nil {
			return err
		}
		_, err = tx.Exec(ctx, `INSERT INTO pending_excuses VALUES ($1,$2,$3)
 ON CONFLICT(member) DO UPDATE SET prompt=excluded.prompt,excuse=excluded.excuse`, member, p.Start, id)
		return err
	})
	if err != nil {
		return err
	}
	w.WriteHeader(204)
	return nil
}

func (s *server) removeExcuse(w http.ResponseWriter, r *http.Request, member string) error {
	tag, err := s.db.Exec(r.Context(), "UPDATE posts SET excuse='' WHERE id::text=$1 AND author=$2", r.PathValue("id"), member)
	if err != nil {
		return err
	}
	if tag.RowsAffected() != 1 {
		return status(404)
	}
	w.WriteHeader(204)
	return nil
}
