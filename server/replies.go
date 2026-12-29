package main

import (
	"errors"
	"mime"
	"net/http"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/jackc/pgx/v5"
)

type Reply struct {
	ID       string    `json:"id"`
	Author   string    `json:"author"`
	Text     string    `json:"text"`
	RealMoji *RealMoji `json:"realMoji,omitempty"`
}

func (s *server) replies(w http.ResponseWriter, r *http.Request, member string) error {
	ctx := r.Context()
	current, err := currentPrompt(ctx, s.db, s.now())
	if err != nil {
		return err
	}
	var parent string
	err = s.db.QueryRow(ctx, `SELECT id::text FROM visible_posts($1,$2) WHERE prompt=$2 AND id::text=$3`, member, current.Start, r.PathValue("id")).Scan(&parent)
	if errors.Is(err, pgx.ErrNoRows) {
		return status(404)
	}
	if err != nil {
		return err
	}
	rows, err := s.db.Query(ctx, `SELECT v.id::text,v.author,v.body,
 CASE WHEN r.slot IS NOT NULL THEN json_build_object('slot',r.slot,'emoji',settings.realmojis[r.slot],
 'selfie',coalesce(s.id::text,'')) END
 FROM visible_replies($1,$2) v JOIN replies r ON r.id=v.id CROSS JOIN settings
 LEFT JOIN selfies s ON s.member=v.author AND s.slot=r.slot
 WHERE v.parent=$3 ORDER BY v.created,v.id`, member, current.Start, parent)
	if err != nil {
		return err
	}
	replies, err := pgx.CollectRows(rows, pgx.RowToStructByPos[Reply])
	if err != nil {
		return err
	}
	return respond(w, 200, replies)
}

func (s *server) reply(w http.ResponseWriter, r *http.Request, member string) error {
	mediaType, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil {
		return status(400)
	}
	switch mediaType {
	case "multipart/form-data":
		return s.upload(w, r, nil, []string{"reaction"}, func(tx pgx.Tx, id string, received time.Time) (any, error) {
			return insertReply(tx, r, member, id, "", received)
		})
	case "application/json":
		var input struct{ Text string }
		if err := readJSON(w, r, 16384, &input); err != nil {
			return status(400)
		}
		text := strings.TrimSpace(input.Text)
		if text == "" || utf8.RuneCountInString(text) > 1000 || strings.ContainsRune(text, 0) {
			return status(400)
		}
		result, err := insertReply(s.db, r, member, nil, text, s.now())
		if err != nil {
			return err
		}
		return respond(w, 201, result)
	default:
		return status(400)
	}
}

func insertReply(db rowSource, r *http.Request, member string, id any, text string, received time.Time) (Reply, error) {
	ctx := r.Context()
	result := Reply{Author: member, Text: text}
	current, err := currentPrompt(ctx, db, received)
	if err != nil {
		return result, err
	}
	err = db.QueryRow(ctx, `INSERT INTO replies(id,parent,responder,body)
 SELECT coalesce($4::uuid,gen_random_uuid()),parent.id,mine.id,$5
 FROM visible_posts($1,$2) parent JOIN posts mine ON mine.prompt=parent.prompt
 WHERE parent.prompt=$2 AND parent.id::text=$3 AND mine.author=$1 RETURNING id::text`,
		member, current.Start, r.PathValue("id"), id, text).Scan(&result.ID)
	if errors.Is(err, pgx.ErrNoRows) {
		return result, status(404)
	}
	return result, err
}

func (s *server) reaction(w http.ResponseWriter, r *http.Request, member string) error {
	ctx := r.Context()
	current, err := currentPrompt(ctx, s.db, s.now())
	if err != nil {
		return err
	}
	var id string
	err = s.db.QueryRow(ctx, `SELECT coalesce(s.id,v.id)::text
 FROM visible_replies($1,$2) v JOIN replies r ON r.id=v.id
 LEFT JOIN selfies s ON s.member=v.author AND s.slot=r.slot
 WHERE v.id::text=$3 AND v.body='' AND (r.slot IS NULL OR s.id IS NOT NULL)`, member, current.Start, r.PathValue("replyId")).Scan(&id)
	if errors.Is(err, pgx.ErrNoRows) {
		return status(404)
	}
	if err != nil {
		return err
	}
	return s.sendPhoto(w, id, "reaction")
}

func (s *server) deleteReply(w http.ResponseWriter, r *http.Request, member string) error {
	ctx := r.Context()
	var id string
	err := s.db.QueryRow(ctx, `DELETE FROM replies r USING posts p
 WHERE r.id::text=$1 AND p.id=r.responder AND p.author=$2 RETURNING r.id::text`, r.PathValue("replyId"), member).Scan(&id)
	if errors.Is(err, pgx.ErrNoRows) {
		return status(404)
	}
	if err != nil {
		return err
	}
	if err := s.remove(ctx, id); err != nil {
		return err
	}
	w.WriteHeader(204)
	return nil
}
