package main

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
)

type Prompt struct {
	Start    int64 `json:"start"`
	Deadline int64 `json:"deadline"`
}

func (p Prompt) late(received time.Time) bool {
	return received.After(time.Unix(p.Deadline, 0).Add(5 * time.Second))
}

type Post struct {
	Locality   string    `json:"locality,omitempty"`
	CapturedAt *int64    `json:"capturedAt,omitempty"`
	Excuse     string    `json:"excuse"`
	Title      string    `json:"title"`
	ID         string    `json:"id"`
	Author     string    `json:"author"`
	Late       bool      `json:"late"`
	MyRealMoji *RealMoji `json:"myRealMoji,omitempty"`
}

type Updates struct {
	IncomingRequestCount int      `json:"incomingRequestCount"`
	InvitationRight      string   `json:"invitationRight"`
	ShareLocality        bool     `json:"shareLocality"`
	Recent               []string `json:"recentExcuses"`
	Pending              string   `json:"pendingExcuse"`
	FirstCamera          string   `json:"firstCamera"`
	Current              Prompt   `json:"current"`
	Upcoming             []Prompt `json:"upcoming"`
	Unlocked             bool     `json:"unlocked"`
	Posts                []Post   `json:"posts"`
}

type rowSource interface {
	QueryRow(context.Context, string, ...any) pgx.Row
}

func currentPrompt(ctx context.Context, db rowSource, at time.Time) (Prompt, error) {
	var p Prompt
	err := db.QueryRow(ctx, "SELECT start_at,deadline FROM prompts WHERE start_at<=$1 ORDER BY start_at DESC LIMIT 1", at.Unix()).Scan(&p.Start, &p.Deadline)
	return p, err
}

func (s *server) updates(w http.ResponseWriter, r *http.Request, member string) error {
	ctx := r.Context()
	current, err := currentPrompt(ctx, s.db, s.now())
	if err != nil {
		return err
	}
	result := Updates{Current: current}
	if err := s.db.QueryRow(ctx, `SELECT first_camera,share_locality,invitation_right,
 (SELECT count(*) FROM approvals received JOIN members sender ON sender.name=received.member
  WHERE received.friend=$1 AND NOT sender.suspended AND NOT EXISTS (
   SELECT FROM approvals sent WHERE sent.member=$1 AND sent.friend=received.member
  )),
 ARRAY(SELECT body FROM recent_excuses JOIN excuses ON id=excuse WHERE member=$1 ORDER BY chosen DESC),
 coalesce((SELECT body FROM pending_excuses JOIN excuses ON id=excuse WHERE member=$1 AND prompt=$2),'')
 FROM members WHERE name=$1`, member, current.Start).Scan(
		&result.FirstCamera, &result.ShareLocality, &result.InvitationRight, &result.IncomingRequestCount,
		&result.Recent, &result.Pending); err != nil {
		return err
	}
	rows, err := s.db.Query(ctx, "SELECT start_at,deadline FROM prompts WHERE start_at>$1 ORDER BY start_at LIMIT 30", current.Start)
	if err != nil {
		return err
	}
	result.Upcoming, err = pgx.CollectRows(rows, pgx.RowToStructByPos[Prompt])
	if err != nil {
		return err
	}
	rows, err = s.db.Query(ctx, `SELECT p.locality,p.captured_at,p.excuse,p.title,p.id::text,p.author,p.late,
 CASE WHEN r.slot IS NOT NULL THEN json_build_object('slot',r.slot,'emoji',settings.realmojis[r.slot],
 'selfie',coalesce(s.id::text,'')) END
 FROM visible_posts($1,$2) p JOIN posts mine ON mine.prompt=p.prompt AND mine.author=$1 CROSS JOIN settings
 LEFT JOIN replies r ON r.parent=p.id AND r.responder=mine.id AND r.slot IS NOT NULL
 LEFT JOIN selfies s ON s.member=$1 AND s.slot=r.slot
 WHERE p.prompt=$2 ORDER BY p.author`, member, current.Start)
	if err != nil {
		return err
	}
	result.Posts, err = pgx.CollectRows(rows, pgx.RowToStructByPos[Post])
	if err != nil {
		return err
	}
	result.Unlocked = len(result.Posts) > 0
	return writeUpdates(w, r, result)
}

func writeUpdates(w http.ResponseWriter, r *http.Request, result Updates) error {
	data, err := json.Marshal(result)
	if err != nil {
		return err
	}
	tag := fmt.Sprintf(`"%x"`, sha256.Sum256(data))
	w.Header().Set("ETag", tag)
	for _, field := range r.Header.Values("If-None-Match") {
		for candidate := range strings.SplitSeq(field, ",") {
			value := strings.TrimSpace(candidate)
			if value == "*" || strings.TrimPrefix(value, "W/") == tag {
				w.WriteHeader(http.StatusNotModified)
				return nil
			}
		}
	}
	w.Header().Set("Content-Type", "application/json")
	_, err = w.Write(data)
	return err
}
