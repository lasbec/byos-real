package main

import (
	"archive/zip"
	"compress/flate"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
)

var memoryPeriod = regexp.MustCompile(`^[0-9]{4}(-0[1-9]|-1[0-2])?$`)
var memoryID = regexp.MustCompile(`^[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}$`)

type exportPost struct {
	ID, Date, Title string
}

func (p exportPost) prefix() string {
	return p.Date + "_" + p.ID
}

func (s *server) exportMemories(w http.ResponseWriter, r *http.Request, member string) error {
	selection := strings.ToLower(r.PathValue("selection"))
	period := memoryPeriod.MatchString(selection)
	if !period && !memoryID.MatchString(selection) {
		return status(400)
	}
	query := r.URL.Query()
	camera := query.Get("camera")
	if query.Has("camera") && (period || len(query["camera"]) != 1 || camera != "front" && camera != "rear") {
		return status(400)
	}
	rows, err := s.db.Query(r.Context(), `SELECT id::text,to_char(day,'YYYY_MM_DD'),title
 FROM posts JOIN prompts ON start_at=prompt
 WHERE author=$1 AND $2 IN (id::text,to_char(day,'YYYY'),to_char(day,'YYYY-MM')) ORDER BY day`, member, selection)
	if err != nil {
		return err
	}
	posts, err := pgx.CollectRows(rows, pgx.RowToStructByPos[exportPost])
	if err != nil {
		return err
	}
	if len(posts) == 0 {
		return status(404)
	}
	if camera != "" {
		w.Header().Set("Content-Disposition", `attachment; filename="`+posts[0].prefix()+"_"+camera+`.jpg"`)
		return s.sendPhoto(w, posts[0].ID, camera)
	}
	name := "memories_" + strings.ReplaceAll(selection, "-", "_")
	if !period {
		name = posts[0].prefix()
	}
	w.Header().Set("Content-Disposition", `attachment; filename="`+name+`.zip"`)
	w.Header().Set("Content-Type", "application/zip")
	archive := zip.NewWriter(w)
	archive.RegisterCompressor(zip.Deflate, func(out io.Writer) (io.WriteCloser, error) {
		return flate.NewWriter(out, flate.NoCompression)
	})
	controller := http.NewResponseController(w)
	for _, post := range posts {
		_ = controller.SetWriteDeadline(time.Now().Add(2 * time.Minute))
		if err := s.archivePost(archive, post); err != nil {
			panic(http.ErrAbortHandler)
		}
	}
	if err := archive.Close(); err != nil {
		panic(http.ErrAbortHandler)
	}
	return nil
}

func (s *server) archivePost(archive *zip.Writer, post exportPost) error {
	for _, camera := range []string{"front", "rear"} {
		entry, err := archive.Create(post.prefix() + "_" + camera + ".jpg")
		if err != nil {
			return err
		}
		file, err := os.Open(filepath.Join(s.media, post.ID, camera))
		if err != nil {
			return err
		}
		_, err = io.Copy(entry, file)
		file.Close()
		if err != nil {
			return err
		}
	}
	if post.Title != "" {
		entry, err := archive.Create(post.prefix() + "_title.txt")
		if err != nil {
			return err
		}
		_, err = io.WriteString(entry, post.Title)
		return err
	}
	return nil
}
