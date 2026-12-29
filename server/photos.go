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

func parsePhotos(reader *multipart.Reader) (map[string][]byte, error) {
	photos := make(map[string][]byte)
	for {
		part, err := reader.NextRawPart()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return nil, status(400)
		}
		camera := part.FormName()
		if (camera != "front" && camera != "rear") || photos[camera] != nil || part.Header.Get("Content-Type") != "image/jpeg" {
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
	if len(photos) != 2 {
		return nil, status(400)
	}
	return photos, nil
}

func (s *server) publish(w http.ResponseWriter, r *http.Request, member string) error {
	start, err := strconv.ParseInt(r.PathValue("prompt"), 10, 64)
	if err != nil {
		return status(400)
	}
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
	photos, err := parsePhotos(parts)
	if err != nil {
		return err
	}
	ctx := r.Context()
	current, err := s.current(ctx, received)
	if err != nil {
		return err
	}
	if current.Start != start {
		return status(409)
	}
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
	post := Post{Author: member, Late: current.late(received)}
	err = tx.QueryRow(ctx, `INSERT INTO posts(id,author,prompt,late)
 SELECT $5,name,$2,$3 FROM members JOIN sessions ON name=member
 WHERE name=$1 AND NOT suspended AND digest=$4 AND expires>now() FOR UPDATE
 ON CONFLICT (prompt,author) DO NOTHING RETURNING id::text`, member, start, post.Late, tokenDigest(r), reserved).Scan(&post.ID)
	if errors.Is(err, pgx.ErrNoRows) {
		if err := tx.Rollback(ctx); err != nil {
			return err
		}
		if _, err := s.authenticate(r); err != nil {
			return err
		}
		return status(409)
	}
	if err != nil {
		return err
	}
	dir := filepath.Join(s.media, post.ID)
	if err := os.Mkdir(dir, 0700); err != nil {
		return err
	}
	for camera, data := range photos {
		if err := os.WriteFile(filepath.Join(dir, camera), data, 0600); err != nil {
			return err
		}
	}
	if err := tx.Commit(ctx); err != nil {
		return err
	}
	return respond(w, 201, post)
}

func (s *server) photo(w http.ResponseWriter, r *http.Request, member string) error {
	camera := r.PathValue("camera")
	if camera != "front" && camera != "rear" {
		return status(404)
	}
	ctx := r.Context()
	current, err := s.current(ctx, s.now())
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
	if camera != "front" && camera != "rear" {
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
	if err := s.remove(ctx, id); err != nil {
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
	return tx.Commit(ctx)
}

func (s *server) cleanup(ctx context.Context) error {
	if _, err := s.db.Exec(ctx, "DELETE FROM sessions WHERE expires<=now(); DELETE FROM invitations WHERE expires<=now()"); err != nil {
		return err
	}
	if _, err := s.db.Exec(ctx, `DELETE FROM posts USING settings
 WHERE retention_days>0 AND prompt <= $1::bigint - retention_days::bigint*86400
 AND prompt < (SELECT max(start_at) FROM prompts WHERE start_at<=$1)`, s.now().Unix()); err != nil {
		return err
	}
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
