package main

import (
	"errors"
	"net/http"
	"strconv"
	"time"

	"github.com/jackc/pgx/v5"
)

type RealMoji struct {
	Slot   int    `json:"slot"`
	Emoji  string `json:"emoji"`
	Selfie string `json:"selfie,omitempty"`
}

func (s *server) realMojis(w http.ResponseWriter, r *http.Request, member string) error {
	rows, err := s.db.Query(r.Context(), `SELECT n,realmojis[n],coalesce(id::text,'')
 FROM settings CROSS JOIN generate_series(1,5) n LEFT JOIN selfies ON member=$1 AND slot=n ORDER BY n`, member)
	if err != nil {
		return err
	}
	slots, err := pgx.CollectRows(rows, pgx.RowToStructByPos[RealMoji])
	if err != nil {
		return err
	}
	return respond(w, 200, slots)
}

func slotNumber(r *http.Request) (int, error) {
	slot, err := strconv.Atoi(r.PathValue("slot"))
	if err != nil || slot < 1 || slot > 5 {
		return 0, status(400)
	}
	return slot, nil
}

func (s *server) selfie(w http.ResponseWriter, r *http.Request, member string) error {
	slot, err := slotNumber(r)
	if err != nil {
		return err
	}
	ctx := r.Context()
	switch r.Method {
	case http.MethodPut:
		return s.upload(w, r, nil, []string{"reaction"}, func(tx pgx.Tx, id string, _ time.Time) (any, error) {
			_, err := tx.Exec(ctx, `INSERT INTO selfies(member,slot,id) VALUES ($1,$2,$3)
 ON CONFLICT(member,slot) DO UPDATE SET id=excluded.id`, member, slot, id)
			return map[string]string{"selfie": id}, err
		})
	case http.MethodDelete:
		var id string
		err := s.db.QueryRow(ctx, `DELETE FROM selfies WHERE member=$1 AND slot=$2 RETURNING id::text`, member, slot).Scan(&id)
		if err == nil {
			err = s.remove(ctx, id)
		}
		if err != nil && !errors.Is(err, pgx.ErrNoRows) {
			return err
		}
		w.WriteHeader(204)
		return nil
	default:
		var id string
		err := s.db.QueryRow(ctx, `SELECT id::text FROM selfies WHERE member=$1 AND slot=$2`, member, slot).Scan(&id)
		if errors.Is(err, pgx.ErrNoRows) {
			return status(404)
		}
		if err != nil {
			return err
		}
		return s.sendPhoto(w, id, "reaction")
	}
}

func (s *server) setRealMoji(w http.ResponseWriter, r *http.Request, member string) error {
	slot, err := slotNumber(r)
	if err != nil {
		return err
	}
	ctx := r.Context()
	current, err := currentPrompt(ctx, s.db, s.now())
	if err != nil {
		return err
	}
	tag, err := s.db.Exec(ctx, `INSERT INTO replies(parent,responder,slot,body)
 SELECT parent.id,mine.id,$4,'' FROM visible_posts($1,$2) parent JOIN posts mine ON mine.prompt=parent.prompt
 WHERE parent.prompt=$2 AND parent.id::text=$3 AND mine.author=$1
 ON CONFLICT(parent,responder) WHERE slot IS NOT NULL DO UPDATE SET slot=excluded.slot`,
		member, current.Start, r.PathValue("id"), slot)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return status(404)
	}
	w.WriteHeader(204)
	return nil
}
