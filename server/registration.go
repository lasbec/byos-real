package main

import (
	"net/http"
	"strings"

	"github.com/jackc/pgx/v5"
	"golang.org/x/crypto/bcrypt"
)

func (s *server) info(w http.ResponseWriter, r *http.Request, _ string) error {
	var policy string
	if err := s.db.QueryRow(r.Context(), "SELECT registration FROM settings").Scan(&policy); err != nil {
		return err
	}
	return respond(w, 200, map[string]string{"registration": policy})
}

func (s *server) register(w http.ResponseWriter, r *http.Request, _ string) error {
	var input struct {
		Username, Password, Invitation string
		Profile
	}
	err := readJSON(w, r, 4096, &input)
	if err != nil || !input.Profile.valid() || !username.MatchString(input.Username) ||
		len(input.Password) < 12 || len(input.Password) > 72 || strings.ContainsRune(input.Invitation, 0) {
		return status(400)
	}
	ctx := r.Context()
	response := 201
	err = pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		var policy string
		if err := tx.QueryRow(ctx, "SELECT registration FROM settings FOR SHARE").Scan(&policy); err != nil {
			return err
		}
		right := "none"
		switch policy {
		case "invite":
			err := tx.QueryRow(ctx, `UPDATE invitations SET uses=uses+1
 WHERE code=$1 AND NOT revoked AND (expires IS NULL OR expires>clock_timestamp())
 AND (max_uses=0 OR uses<max_uses) RETURNING grant_right`, input.Invitation).Scan(&right)
			if err == pgx.ErrNoRows {
				var reason string
				if err := tx.QueryRow(ctx, `SELECT coalesce((SELECT status FROM invitation_details
 WHERE code=$1),'invalid')`, input.Invitation).Scan(&reason); err != nil {
					return err
				}
				w.Header().Set("Invitation-Status", reason)
				return status(403)
			}
			if err != nil {
				return err
			}
		case "approval":
			response = 202
		case "open":
		default:
			return status(403)
		}
		hash, err := bcrypt.GenerateFromPassword([]byte(input.Password), bcrypt.DefaultCost)
		if err != nil {
			return err
		}
		tag, err := tx.Exec(ctx, `INSERT INTO members(name,password_hash,pending,display_name,bio,first_camera,invitation_right,share_locality)
 VALUES ($1,$2,$3,$4,$5,$6,$7,$8) ON CONFLICT DO NOTHING`,
			input.Username, string(hash), response == 202, input.DisplayName, input.Bio, input.FirstCamera, right, input.ShareLocality)
		if err != nil {
			return err
		}
		if tag.RowsAffected() != 1 {
			return status(409)
		}
		return nil
	})
	if err != nil {
		return err
	}
	w.WriteHeader(response)
	return nil
}
