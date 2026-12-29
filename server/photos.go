package main

import (
	"bytes"
	"context"
	"errors"
	"image/jpeg"
	"io"
	"mime/multipart"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/jackc/pgx/v5"
)

const maxPhoto = 5 << 20
const maxRequest = 11 << 20

func sanitize(raw []byte) ([]byte, error) {
	if len(raw) > maxPhoto {
		return nil, status(413)
	}
	config, err := jpeg.DecodeConfig(bytes.NewReader(raw))
	if err != nil {
		return nil, status(400)
	}
	if int64(config.Width)*int64(config.Height) > 8_000_000 {
		return nil, status(413)
	}
	reader := bytes.NewReader(raw)
	photo, err := jpeg.Decode(reader)
	if err != nil || reader.Len() != 0 || !bytes.HasSuffix(raw, []byte{0xff, 0xd9}) {
		return nil, status(400)
	}
	var clean bytes.Buffer
	if err := jpeg.Encode(&clean, photo, &jpeg.Options{Quality: 88}); err != nil {
		return nil, status(400)
	}
	return clean.Bytes(), nil
}

func parsePhotos(reader *multipart.Reader, metadata map[string]*string, fields ...string) (map[string][]byte, error) {
	photos := make(map[string][]byte, len(fields))
	for _, name := range fields {
		photos[name] = nil
	}
	for {
		part, err := reader.NextRawPart()
		if err == io.EOF {
			break
		}
		if err != nil {
			return nil, status(400)
		}
		camera := part.FormName()
		if value, ok := metadata[camera]; ok {
			data, err := io.ReadAll(io.LimitReader(part, 257))
			if err != nil || len(data) > 256 {
				return nil, status(400)
			}
			*value = string(data)
			delete(metadata, camera)
			continue
		}
		if data, ok := photos[camera]; !ok || data != nil || part.Header.Get("Content-Type") != "image/jpeg" {
			return nil, status(400)
		}
		raw, err := io.ReadAll(io.LimitReader(part, maxPhoto+1))
		if err != nil {
			return nil, status(400)
		}
		photos[camera], err = sanitize(raw)
		if err != nil {
			return nil, err
		}
	}
	for _, data := range photos {
		if data == nil {
			return nil, status(400)
		}
	}
	return photos, nil
}

func (s *server) publish(w http.ResponseWriter, r *http.Request, member string) error {
	start, err := strconv.ParseInt(r.PathValue("prompt"), 10, 64)
	if err != nil {
		return status(400)
	}
	var title, captured, locality string
	metadata := map[string]*string{"title": &title, "capturedAt": &captured, "locality": &locality}
	return s.upload(w, r, metadata, []string{"front", "rear"}, func(tx pgx.Tx, id string, received time.Time) (any, error) {
		if !validTitle(title) || !validTitle(locality) {
			return nil, status(400)
		}
		ctx := r.Context()
		current, err := currentPrompt(ctx, tx, received)
		if err != nil {
			return nil, err
		}
		if current.Start != start {
			return nil, status(409)
		}
		post := Post{Title: title, ID: id, Author: member, Late: current.late(received)}
		if _, absent := metadata["capturedAt"]; !absent {
			seconds, err := strconv.ParseUint(captured, 10, 64)
			if err != nil || seconds > 253402300799 {
				return nil, status(400)
			}
			timestamp := int64(seconds)
			post.CapturedAt = &timestamp
		}
		if name := strings.TrimSpace(locality); name != "" {
			var allowed bool
			if err := tx.QueryRow(ctx, "SELECT share_locality FROM members WHERE name=$1", member).Scan(&allowed); err != nil {
				return nil, err
			}
			if allowed {
				post.Locality = name
			}
		}
		err = tx.QueryRow(ctx, `WITH selected AS (DELETE FROM pending_excuses WHERE member=$1 RETURNING prompt,excuse)
 SELECT coalesce((SELECT body FROM selected JOIN excuses ON id=excuse WHERE prompt=$2),'')`, member, start).Scan(&post.Excuse)
		if err != nil {
			return nil, err
		}
		tag, err := tx.Exec(ctx, `INSERT INTO posts(id,author,prompt,late,title,excuse,captured_at,locality) VALUES ($1,$2,$3,$4,$5,$6,$7,$8)
 ON CONFLICT(prompt,author) DO NOTHING`, id, member, start, post.Late, title, post.Excuse, post.CapturedAt, post.Locality)
		if err != nil {
			return nil, err
		}
		if tag.RowsAffected() != 1 {
			return nil, status(409)
		}
		return post, nil
	})
}

type saveUpload func(pgx.Tx, string, time.Time) (any, error)

func (s *server) upload(w http.ResponseWriter, r *http.Request, metadata map[string]*string, fields []string, save saveUpload) error {
	select {
	case s.uploads <- struct{}{}:
		defer func() { <-s.uploads }()
	default:
		return status(503)
	}
	raw, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxRequest))
	if err != nil {
		var limit *http.MaxBytesError
		if errors.As(err, &limit) {
			return status(413)
		}
		return status(400)
	}
	received := s.now()
	r.Body = io.NopCloser(bytes.NewReader(raw))
	parts, err := r.MultipartReader()
	if err != nil {
		return status(400)
	}
	photos, err := parsePhotos(parts, metadata, fields...)
	if err != nil {
		return err
	}
	ctx := r.Context()
	var reserved string
	err = s.db.QueryRow(ctx, "INSERT INTO pending_deletions VALUES (gen_random_uuid()) RETURNING id::text").Scan(&reserved)
	if err != nil {
		return err
	}
	tx, err := s.db.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(context.Background())
	tag, err := tx.Exec(ctx, "DELETE FROM pending_deletions WHERE id=$1", reserved)
	if err != nil {
		return err
	}
	if tag.RowsAffected() != 1 {
		return status(503)
	}
	var active string
	err = tx.QueryRow(ctx, `SELECT name FROM members JOIN sessions ON name=member
 WHERE NOT suspended AND NOT pending AND digest=$1 AND expires>now() FOR UPDATE`, tokenDigest(r)).Scan(&active)
	if errors.Is(err, pgx.ErrNoRows) {
		return status(401)
	}
	if err != nil {
		return err
	}
	result, err := save(tx, reserved, received)
	if err != nil {
		return err
	}
	dir := filepath.Join(s.media, reserved)
	if err := os.Mkdir(dir, 0700); err != nil {
		return err
	}
	for camera, data := range photos {
		if err := writePhoto(filepath.Join(dir, camera), data); err != nil {
			return err
		}
	}
	if err := syncDirectory(dir); err != nil {
		return err
	}
	if err := syncDirectory(s.media); err != nil {
		return err
	}
	if err := tx.Commit(ctx); err != nil {
		return err
	}
	return respond(w, 201, result)
}

func writePhoto(path string, data []byte) error {
	file, err := os.OpenFile(path, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if err != nil {
		return err
	}
	if _, err = file.Write(data); err == nil {
		err = file.Sync()
	}
	return errors.Join(err, file.Close())
}

func syncDirectory(path string) error {
	dir, err := os.Open(path)
	if err != nil {
		return err
	}
	return errors.Join(dir.Sync(), dir.Close())
}

func (s *server) photo(w http.ResponseWriter, r *http.Request, member string) error {
	camera := r.PathValue("camera")
	if camera != "front" && camera != "rear" {
		return status(404)
	}
	ctx := r.Context()
	current, err := currentPrompt(ctx, s.db, s.now())
	if err != nil {
		return err
	}
	var id string
	err = s.db.QueryRow(ctx, "SELECT id::text FROM visible_posts($1,$2) WHERE id::text=$3", member, current.Start, r.PathValue("id")).Scan(&id)
	if errors.Is(err, pgx.ErrNoRows) {
		return status(404)
	}
	if err != nil {
		return err
	}
	return s.sendPhoto(w, id, camera)
}

func (s *server) sendPhoto(w http.ResponseWriter, id, camera string) error {
	if camera != "front" && camera != "rear" && camera != "reaction" {
		return status(404)
	}
	file, err := os.Open(filepath.Join(s.media, id, camera))
	if errors.Is(err, os.ErrNotExist) {
		return status(404)
	}
	if err != nil {
		return err
	}
	defer file.Close()
	w.Header().Set("Content-Type", "image/jpeg")
	_, err = io.Copy(w, file)
	return err
}

func (s *server) deletePost(w http.ResponseWriter, r *http.Request, member string) error {
	ctx := r.Context()
	var id string
	err := s.db.QueryRow(ctx, `DELETE FROM posts WHERE author=$1 AND id::text=$2 RETURNING id::text`, member, r.PathValue("id")).Scan(&id)
	if errors.Is(err, pgx.ErrNoRows) {
		return status(404)
	}
	if err != nil {
		return err
	}
	if err := s.removeDue(ctx); err != nil {
		return err
	}
	w.WriteHeader(204)
	return nil
}

func (s *server) remove(ctx context.Context, id string) error {
	tx, err := s.db.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(context.Background())
	tag, err := tx.Exec(ctx, "DELETE FROM pending_deletions WHERE id=$1", id)
	if err != nil || tag.RowsAffected() == 0 {
		return err
	}
	if err := os.RemoveAll(filepath.Join(s.media, id)); err != nil {
		return err
	}
	if err := syncDirectory(s.media); err != nil {
		return err
	}
	return tx.Commit(ctx)
}

func (s *server) cleanup(ctx context.Context) error {
	if _, err := s.db.Exec(ctx, "DELETE FROM pending_excuses WHERE prompt < (SELECT max(start_at) FROM prompts WHERE start_at<=$1)", s.now().Unix()); err != nil {
		return err
	}
	if _, err := s.db.Exec(ctx, "DELETE FROM sessions WHERE expires<=now()"); err != nil {
		return err
	}
	if _, err := s.db.Exec(ctx, `DELETE FROM posts USING settings
 WHERE retention_days>0 AND prompt <= $1::bigint - retention_days::bigint*86400
 AND prompt < (SELECT max(start_at) FROM prompts WHERE start_at<=$1)`, s.now().Unix()); err != nil {
		return err
	}
	return s.removeDue(ctx)
}

func (s *server) removeDue(ctx context.Context) error {
	rows, err := s.db.Query(ctx, "SELECT id::text FROM pending_deletions WHERE due_at<=now()")
	if err != nil {
		return err
	}
	ids, err := pgx.CollectRows(rows, pgx.RowTo[string])
	if err != nil {
		return err
	}
	var failures []error
	for _, id := range ids {
		if err := s.remove(ctx, id); err != nil {
			failures = append(failures, err)
		}
	}
	return errors.Join(failures...)
}

func validTitle(title string) bool {
	return utf8.ValidString(title) && utf8.RuneCountInString(title) <= 64 && !strings.ContainsAny(title, "\x00\r\n\u0085\u2028\u2029")
}
func (s *server) editTitle(w http.ResponseWriter, r *http.Request, member string) error {
	var input struct{ Title *string }
	if readJSON(w, r, 1024, &input) != nil || input.Title == nil || !validTitle(*input.Title) {
		return status(400)
	}
	tag, err := s.db.Exec(r.Context(), "UPDATE posts SET title=$1 WHERE id::text=$2 AND author=$3", *input.Title, r.PathValue("id"), member)
	if err != nil {
		return err
	}
	if tag.RowsAffected() != 1 {
		return status(404)
	}
	w.WriteHeader(204)
	return nil
}
