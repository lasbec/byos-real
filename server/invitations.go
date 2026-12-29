package main

import (
	"context"
	"crypto/rand"
	"net/url"
	"strconv"
	"time"
)

type invitation struct {
	Code    string `json:"code"`
	Expires int64  `json:"expires"`
	Uses    int64  `json:"uses"`
	MaxUses int    `json:"maxUses"`
	Status  string `json:"status"`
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
	Days    int `json:"days"`
	MaxUses int `json:"maxUses"`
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
	return inviteOptions{Days: days, MaxUses: maxUses}, nil
}

func (s *server) adminInvitations(ctx context.Context, filters url.Values) (adminList[invitation], error) {
	filters = adminFilters(filters)
	filters.Del("q")
	return adminRows[invitation](ctx, s.db, filters, "invitations", `
 SELECT code,expires_at,uses,max_uses,status FROM invitation_details
 WHERE $1::text='' ORDER BY created DESC, code LIMIT $2 OFFSET $3`)
}

func (s *server) newInvitation(ctx context.Context, options inviteOptions) error {
	if options.Days < 0 || options.Days > 36500 || options.MaxUses < 0 || options.MaxUses > 2147483647 {
		return status(400)
	}
	tag, err := s.db.Exec(ctx, `INSERT INTO invitations(code,expires,max_uses)
 SELECT $1,now()+NULLIF($2::integer,0)*interval '24 hours',$3 FROM settings WHERE registration='invite'`,
		rand.Text(), options.Days, options.MaxUses)
	if err == nil && tag.RowsAffected() == 0 {
		return status(403)
	}
	return err
}
