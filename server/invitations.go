package main

import (
	"context"
	"crypto/rand"
	"net/http"
	"net/url"
	"strconv"
	"time"

	"github.com/jackc/pgx/v5"
)

const inviteColumns = "code,expires_at,uses,max_uses,status,id::text,coalesce(creator,''),grant_right"

type invitation struct {
	Code    string `json:"code"`
	Expires int64  `json:"expires"`
	Uses    int64  `json:"uses"`
	MaxUses int    `json:"maxUses"`
	Status  string `json:"status"`
	ID      string `json:"id"`
	Creator string `json:"-"`
	Grant   string `json:"grant"`
}

func (i invitation) Expiry() string {
	if i.Expires == 0 {
		return "Never"
	}
	return time.Unix(i.Expires, 0).UTC().Format("2006-01-02 15:04 UTC")
}

func (i invitation) Remaining() string {
	if i.MaxUses == 0 {
		return "Unlimited"
	}
	return strconv.FormatInt(int64(i.MaxUses)-i.Uses, 10)
}

type inviteOptions struct {
	Grant   string `json:"grant"`
	Days    int    `json:"days"`
	MaxUses int    `json:"maxUses"`
}

func inviteLimits(form url.Values) (inviteOptions, error) {
	days, err := strconv.Atoi(form.Get("days"))
	if err != nil {
		return inviteOptions{}, status(400)
	}
	maxUses, err := strconv.Atoi(form.Get("maxUses"))
	if err != nil {
		return inviteOptions{}, status(400)
	}
	return inviteOptions{Grant: form.Get("grant"), Days: days, MaxUses: maxUses}, nil
}

func (s *server) adminInvitations(ctx context.Context, filters url.Values) (adminList[invitation], error) {
	return adminRows[invitation](ctx, s.db, filters, "invitations", `
 SELECT `+inviteColumns+` FROM invitation_details
 WHERE strpos(lower(coalesce(creator,'Administrator')),lower($1))>0 ORDER BY created DESC, code LIMIT $2 OFFSET $3`)
}

func (s *server) newInvitation(ctx context.Context, options inviteOptions) error {
	if options.Grant == "" {
		options.Grant = "none"
	}
	return s.issueInvite(ctx, "", options)
}

type inviteAccess struct {
	Enabled bool         `json:"enabled"`
	Right   string       `json:"right"`
	MaxDays int          `json:"maxDays"`
	MaxUses int          `json:"maxUses"`
	Links   []invitation `json:"links"`
}

func (s *server) inviteAccess(w http.ResponseWriter, r *http.Request, member string) error {
	ctx := r.Context()
	access := inviteAccess{Links: []invitation{}}
	err := pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		if err := access.load(ctx, tx, member); err != nil || access.Right == "none" {
			return err
		}
		rows, err := tx.Query(ctx, `SELECT `+inviteColumns+` FROM invitation_details
 WHERE creator=$1 AND status='active' ORDER BY created DESC`, member)
		if err != nil {
			return err
		}
		access.Links, err = pgx.CollectRows(rows, pgx.RowToStructByPos[invitation])
		return err
	})
	if err != nil {
		return err
	}
	return respond(w, 200, access)
}

func (a *inviteAccess) load(ctx context.Context, tx pgx.Tx, member string) error {
	return tx.QueryRow(ctx, `SELECT registration='invite',invitation_right,invite_days,invite_uses
 FROM settings,members WHERE name=$1 AND NOT suspended AND NOT pending FOR SHARE`, member).Scan(
		&a.Enabled, &a.Right, &a.MaxDays, &a.MaxUses)
}

func (s *server) createInvite(w http.ResponseWriter, r *http.Request, member string) error {
	var options inviteOptions
	if err := readJSON(w, r, 4096, &options); err != nil {
		return err
	}
	if err := s.issueInvite(r.Context(), member, options); err != nil {
		return err
	}
	w.WriteHeader(201)
	return nil
}

func (s *server) revokeInvite(w http.ResponseWriter, r *http.Request, member string) error {
	tag, err := s.db.Exec(r.Context(), `UPDATE invitations SET revoked=true WHERE creator=$1 AND id::text=$2`,
		member, r.PathValue("invitation"))
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return status(404)
	}
	w.WriteHeader(204)
	return nil
}

func validRight(right string) bool {
	return right == "none" || right == "invitation" || right == "extended"
}

func (s *server) issueInvite(ctx context.Context, member string, options inviteOptions) error {
	if options.Days < 0 || options.Days > 36500 || options.MaxUses < 0 || options.MaxUses > 2147483647 || !validRight(options.Grant) {
		return status(400)
	}
	return pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		if member != "" {
			var access inviteAccess
			err := access.load(ctx, tx, member)
			if err == pgx.ErrNoRows {
				return status(403)
			}
			if err != nil {
				return err
			}
			if access.Right == "none" || (access.Right == "invitation" &&
				(options.Grant != "none" || options.Days == 0 || options.Days > access.MaxDays ||
					options.MaxUses == 0 || options.MaxUses > access.MaxUses)) {
				return status(403)
			}
		}
		tag, err := tx.Exec(ctx, `INSERT INTO invitations(code,expires,max_uses,creator,grant_right)
 SELECT $1,now()+NULLIF($2::integer,0)*interval '24 hours',$3,NULLIF($4,''),$5
 FROM settings WHERE registration='invite'`, rand.Text(), options.Days, options.MaxUses, member, options.Grant)
		if err == nil && tag.RowsAffected() == 0 {
			return status(403)
		}
		return err
	})
}
