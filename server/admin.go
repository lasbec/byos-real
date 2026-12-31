package main

import (
	"context"
	"crypto/rand"
	"crypto/subtle"
	"embed"
	"encoding/base64"
	"errors"
	"fmt"
	"html/template"
	"io/fs"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"github.com/forPelevin/gomoji"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/skip2/go-qrcode"
	"golang.org/x/crypto/bcrypt"
)

//go:embed admin/*.html admin/*.js admin/*.css admin/*.svg admin/htmx.LICENSE admin/noto
var assets embed.FS

func inviteQR(host, code string) (template.URL, error) {
	png, err := qrcode.Encode("https://"+host+"/join#"+code, qrcode.Medium, 256)
	if err != nil {
		return "", err
	}
	return template.URL("data:image/png;base64," + base64.StdEncoding.EncodeToString(png)), nil
}

var dashboard = template.Must(template.New("index.html").Funcs(template.FuncMap{"inviteQR": inviteQR}).ParseFS(assets, "admin/index.html", "admin/invitations.html"))

type adminSession struct {
	mu     sync.Mutex
	token  string
	expiry time.Time
	now    func() time.Time
}

const adminCookie = "__Host-byos-admin"

func (a *adminSession) authenticated(r *http.Request) bool {
	cookie, err := r.Cookie(adminCookie)
	if err != nil {
		return false
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	return a.now().Before(a.expiry) && subtle.ConstantTimeCompare([]byte(cookie.Value), []byte(a.token)) == 1
}

func (a *adminSession) change(w http.ResponseWriter, signIn bool) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if !signIn {
		a.token = ""
		a.expiry = time.Time{}
		clearAdminCookie(w)
		return
	}
	a.token = rand.Text() + rand.Text()
	a.expiry = a.now().Add(time.Hour)
	http.SetCookie(w, &http.Cookie{Name: adminCookie, Value: a.token, Secure: true, HttpOnly: true, Path: "/", SameSite: http.SameSiteStrictMode})
}

func clearAdminCookie(w http.ResponseWriter) {
	http.SetCookie(w, &http.Cookie{Name: adminCookie, MaxAge: -1, Secure: true, HttpOnly: true, Path: "/", SameSite: http.SameSiteStrictMode})
}

func expiredAdmin(w http.ResponseWriter, r *http.Request) {
	clearAdminCookie(w)
	query := adminFilters(r.URL.Query())
	query.Set("expired", "1")
	if r.PathValue("camera") != "" {
		query.Set("view", "moderation")
	}
	target := "/admin?" + query.Encode()
	if r.Header.Get("HX-Request") == "true" {
		w.Header().Set("HX-Redirect", target)
		w.WriteHeader(http.StatusNoContent)
		return
	}
	http.Redirect(w, r, target, http.StatusSeeOther)
}

func (s *server) mountAdmin(mux *http.ServeMux) {
	mux.HandleFunc("GET /join", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Security-Policy", "default-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; object-src 'none'")
		w.Header().Set("Referrer-Policy", "no-referrer")
		http.ServeFileFS(w, r, assets, "admin/join.html")
	})
	mux.HandleFunc("GET /join.js", func(w http.ResponseWriter, r *http.Request) {
		http.ServeFileFS(w, r, assets, "admin/join.js")
	})
	for _, name := range []string{
		"style.css", "logo-standard.svg", "logo-icon.svg",
		"noto/NotoSerif-BoldItalic.woff2", "noto/NotoSerif-Regular.woff2", "noto/OFL.txt",
	} {
		mux.HandleFunc("GET /admin/"+name, func(w http.ResponseWriter, r *http.Request) {
			http.ServeFileFS(w, r, assets, "admin/"+name)
		})
	}
	secret := os.Getenv("ADMIN_TOKEN")
	if len(secret) < 32 {
		return
	}
	admin := &adminSession{now: s.now}
	s.mountUpdates(mux, admin)
	mux.HandleFunc("GET /admin/htmx.min.js", func(w http.ResponseWriter, r *http.Request) {
		http.ServeFileFS(w, r, assets, "admin/htmx.min.js")
	})
	mux.HandleFunc("GET /admin/emojis.js", func(w http.ResponseWriter, r *http.Request) {
		http.ServeFileFS(w, r, assets, "admin/emojis.js")
	})
	mux.HandleFunc("GET /admin/emojis", s.handle(func(w http.ResponseWriter, r *http.Request, _ string) error {
		if !admin.authenticated(r) {
			return status(401)
		}
		catalog := make(map[string]string)
		for _, emoji := range gomoji.AllEmojis() {
			catalog[emoji.Character] = emoji.UnicodeName
		}
		return respond(w, 200, catalog)
	}, false))
	mux.HandleFunc("GET /admin/photos/{id}/{camera}", s.handle(func(w http.ResponseWriter, r *http.Request, _ string) error {
		if !admin.authenticated(r) {
			if _, err := r.Cookie(adminCookie); err != nil {
				return status(401)
			}
			expiredAdmin(w, r)
			return nil
		}
		var id string
		query := "SELECT id::text FROM posts WHERE id::text=$1"
		if r.PathValue("camera") == "reaction" {
			query = `SELECT r.id::text FROM replies r WHERE r.id::text=$1 AND body='' AND slot IS NULL
 UNION ALL SELECT id::text FROM selfies WHERE id::text=$1`
		}
		err := s.db.QueryRow(r.Context(), query, r.PathValue("id")).Scan(&id)
		if errors.Is(err, pgx.ErrNoRows) {
			return status(404)
		}
		if err != nil {
			return err
		}
		return s.sendPhoto(w, id, r.PathValue("camera"))
	}, false))
	mux.Handle("/admin", http.NewCrossOriginProtection().Handler(s.handle(func(w http.ResponseWriter, r *http.Request, _ string) error {
		w.Header().Set("Content-Security-Policy", "default-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'; object-src 'none'")
		w.Header().Set("Referrer-Policy", "same-origin")
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		authenticated := admin.authenticated(r)
		switch r.Method {
		case "GET":
			if !authenticated {
				if r.URL.Query().Get("expired") == "1" {
					return dashboard.Execute(w, adminPage{Host: r.Host, Error: "Session expired"})
				}
				if _, err := r.Cookie(adminCookie); err == nil || r.Header.Get("HX-Request") == "true" {
					expiredAdmin(w, r)
					return nil
				}
				return dashboard.Execute(w, adminPage{Host: r.Host})
			}
			return s.renderAdmin(w, r)
		case "POST":
			if r.Header.Get("Origin") != "https://"+r.Host {
				return status(403)
			}
			r.Body = http.MaxBytesReader(w, r.Body, 8192)
			if err := r.ParseForm(); err != nil {
				return status(400)
			}
			action := r.PostForm.Get("action")
			switch {
			case action == "login":
				if subtle.ConstantTimeCompare(digest(secret), digest(r.PostForm.Get("token"))) != 1 {
					w.WriteHeader(401)
					return dashboard.Execute(w, adminPage{Host: r.Host, Error: "The administration key was rejected."})
				}
				admin.change(w, true)
			case !authenticated:
				expiredAdmin(w, r)
				return nil
			case action == "logout":
				admin.change(w, false)
			default:
				if err := s.changeCommunity(r, action); err != nil {
					return err
				}
			}
			target := "/admin"
			if action != "logout" {
				if query := adminFilters(r.URL.Query()).Encode(); query != "" {
					target += "?" + query
				}
			}
			http.Redirect(w, r, target, http.StatusSeeOther)
			return nil
		default:
			return status(405)
		}
	}, false)))
}

type pendingMember struct{ Name string }
type adminMember struct {
	InvitationRight string
	Name            string
	Suspended       bool
	Count           int
}
type communitySettings struct {
	Registration                  string
	FriendsOnly                   bool
	Timezone                      string
	Start, End, Window, Retention int
}
type moderatedPost struct {
	ID, Author, Day, Title, Excuse string
	Late                           bool
}
type catalogRow struct{ ID, Body string }
type moderatedReply struct {
	ID, Author, Recipient, Text, Sent, Emoji, Selfie string
}
type adminPage struct {
	Updates     bool
	InviteCaps  inviteOptions
	SignedIn    bool
	View        string
	RealMojis   []string
	Host        string
	Invitations adminList[invitation]
	Pending     adminList[pendingMember]
	Error       string
	Members     adminList[adminMember]
	MemberCount int
	Search      string
	Posts       adminList[moderatedPost]
	Excuses     adminList[catalogRow]
	Replies     adminList[moderatedReply]
	Count       int
	Storage     string
	FreeSpace   string
	LowSpace    bool
	Settings    communitySettings
}

func (s *server) renderAdmin(w http.ResponseWriter, r *http.Request) error {
	ctx := r.Context()
	page := adminPage{SignedIn: true, Host: r.Host}
	cfg := &page.Settings
	err := s.db.QueryRow(ctx, `SELECT registration,friends_only,timezone,start_hour,end_hour,window_seconds,retention_days,realmojis,
 (SELECT count(*) FROM posts), (SELECT count(*) FROM members WHERE NOT pending) FROM settings`).Scan(&cfg.Registration, &cfg.FriendsOnly, &cfg.Timezone, &cfg.Start, &cfg.End, &cfg.Window, &cfg.Retention, &page.RealMojis, &page.Count, &page.MemberCount)
	if err != nil {
		return err
	}
	filters := adminFilters(r.URL.Query())
	page.Search = filters.Get("q")
	page.View = filters.Get("view")
	switch page.View {
	case "members":
		page.Members, err = adminRows[adminMember](ctx, s.db, filters, "members", `
 SELECT invitation_right,name,suspended,count(p.id) FROM members LEFT JOIN posts p ON p.author=name
 WHERE NOT pending AND strpos(lower(name), lower($1))>0 GROUP BY name ORDER BY name LIMIT $2 OFFSET $3`)
		if err != nil {
			return err
		}
		page.Invitations, err = s.adminInvitations(ctx, filters)
		if err != nil {
			return err
		}
		page.Pending, err = adminRows[pendingMember](ctx, s.db, filters, "pending", `
 SELECT name FROM members WHERE pending AND strpos(lower(name), lower($1))>0 ORDER BY name LIMIT $2 OFFSET $3`)
	case "moderation":
		page.Posts, err = adminRows[moderatedPost](ctx, s.db, filters, "posts", `
 SELECT id::text,author,day::text,title,excuse,late FROM posts JOIN prompts ON start_at=prompt WHERE strpos(lower(author), lower($1))>0
 ORDER BY prompt DESC,author LIMIT $2 OFFSET $3`)
		if err != nil {
			return err
		}
		page.Excuses, err = adminRows[catalogRow](ctx, s.db, filters, "excuses", `
 SELECT id::text,body FROM excuses WHERE $1::text IS NOT NULL ORDER BY body LIMIT $2 OFFSET $3`)
		if err != nil {
			return err
		}
		page.Replies, err = adminRows[moderatedReply](ctx, s.db, filters, "replies", `
 SELECT r.id::text, author.author, parent.author, r.body, to_char(r.created AT TIME ZONE 'UTC','YYYY-MM-DD HH24:MI'),
 COALESCE(settings.realmojis[r.slot],''),COALESCE(selfies.id::text,'')
 FROM replies r JOIN posts author ON r.responder=author.id JOIN posts parent ON r.parent=parent.id
 CROSS JOIN settings LEFT JOIN selfies ON selfies.member=author.author AND selfies.slot=r.slot
 WHERE strpos(lower(author.author),lower($1))>0 ORDER BY r.created DESC,r.id LIMIT $2 OFFSET $3`)
		if err != nil {
			return err
		}
	default:
		err = s.db.QueryRow(ctx, "SELECT invite_days,invite_uses FROM settings").Scan(&page.InviteCaps.Days, &page.InviteCaps.MaxUses)
		if err != nil {
			return err
		}
		err = s.storageUsage(ctx, &page)
		page.Updates = os.Getenv("UPDATE_SOCKET") != ""
	}
	if err != nil {
		return err
	}
	return dashboard.Execute(w, page)
}

func (s *server) storageUsage(ctx context.Context, page *adminPage) error {
	var size int64
	err := filepath.WalkDir(s.media, func(path string, d fs.DirEntry, err error) error {
		if errors.Is(err, fs.ErrNotExist) {
			return nil
		}
		if err != nil {
			return err
		}
		if d.Type().IsRegular() {
			info, err := d.Info()
			if errors.Is(err, fs.ErrNotExist) {
				return nil
			}
			if err != nil {
				return err
			}
			size += info.Size()
		}
		return ctx.Err()
	})
	if err != nil {
		return err
	}
	page.Storage = fmt.Sprintf("%.1f MiB", float64(size)/(1<<20))
	available, total, err := mediaSpace(s.media)
	if err != nil || total == 0 {
		page.FreeSpace = "Free space unavailable"
	} else {
		page.FreeSpace = fmt.Sprintf("%.1f GiB available", float64(available)/(1<<30))
		page.LowSpace = lowSpace(available, total)
	}
	return nil
}

func lowSpace(available, total uint64) bool {
	return available < 1<<30 || available < total/20
}

func (s *server) changeCommunity(r *http.Request, action string) error {
	ctx := r.Context()
	form := r.PostForm
	name := form.Get("name")
	switch action {
	case "member-right":
		if !validRight(form.Get("grant")) {
			return status(400)
		}
		_, err := s.db.Exec(ctx, "UPDATE members SET invitation_right=$2 WHERE name=$1 AND NOT pending", name, form.Get("grant"))
		return err
	case "invite-caps":
		options, err := inviteLimits(form)
		if err != nil || options.Days < 1 || options.Days > 36500 || options.MaxUses < 1 || options.MaxUses > 2147483647 {
			return status(400)
		}
		_, err = s.db.Exec(ctx, "UPDATE settings SET invite_days=$1,invite_uses=$2", options.Days, options.MaxUses)
		return err
	case "invite":
		options, err := inviteLimits(form)
		if err != nil {
			return err
		}
		return s.newInvitation(ctx, options)
	case "revoke":
		_, err := s.db.Exec(ctx, "UPDATE invitations SET revoked=true WHERE code=$1", form.Get("code"))
		return err
	case "accept":
		_, err := s.db.Exec(ctx, "UPDATE members SET pending=false WHERE name=$1 AND pending", name)
		return err
	case "decline":
		_, err := s.db.Exec(ctx, "DELETE FROM members WHERE name=$1 AND pending", name)
		return err
	case "suspend", "restore":
		_, err := s.db.Exec(ctx, "UPDATE members SET suspended=$1 WHERE name=$2", action == "suspend", name)
		return err
	case "create", "reset":
		password := form.Get("password")
		if !username.MatchString(name) || len(password) < 12 || len(password) > 72 {
			return status(400)
		}
		hash, err := bcrypt.GenerateFromPassword([]byte(password), bcrypt.DefaultCost)
		if err != nil {
			return err
		}
		if action == "create" {
			tag, err := s.db.Exec(ctx, "INSERT INTO members(name,password_hash) VALUES ($1,$2) ON CONFLICT DO NOTHING", name, string(hash))
			if err == nil && tag.RowsAffected() == 0 {
				return status(409)
			}
			return err
		}
		_, err = s.db.Exec(ctx, `WITH changed AS (UPDATE members SET password_hash=$2 WHERE name=$1 RETURNING name)
  DELETE FROM sessions USING changed WHERE member=changed.name`, name, string(hash))
		return err
	case "clear-excuse", "delete-excuse", "edit-excuse", "add-excuse":
		query := "UPDATE posts SET excuse='' WHERE id::text=$1"
		args := []any{form.Get("id")}
		switch action {
		case "delete-excuse":
			query = "DELETE FROM excuses WHERE id::text=$1"
		case "edit-excuse", "add-excuse":
			body := strings.TrimSpace(form.Get("body"))
			if body == "" || !utf8.ValidString(body) || utf8.RuneCountInString(body) > 36 || strings.ContainsAny(body, "\x00\r\n") {
				return status(400)
			}
			if action == "add-excuse" {
				query = "INSERT INTO excuses(body) VALUES ($1)"
				args = []any{body}
			} else {
				query = "UPDATE excuses SET body=$2 WHERE id::text=$1"
				args = append(args, body)
			}
		}
		tag, err := s.db.Exec(ctx, query, args...)
		if pg, ok := errors.AsType[*pgconn.PgError](err); ok && pg.Code == "23505" {
			return status(409)
		}
		if err == nil && tag.RowsAffected() == 0 {
			return status(404)
		}
		return err
	case "delete", "delete-reply":
		query := "DELETE FROM posts WHERE id::text=$1"
		if action == "delete-reply" {
			query = "DELETE FROM replies WHERE id::text=$1"
		}
		tag, err := s.db.Exec(ctx, query, form.Get("id"))
		if err != nil {
			return err
		}
		if tag.RowsAffected() == 0 {
			return status(404)
		}
		return s.removeDue(ctx)
	case "realmojis":
		emojis := form["emoji"]
		if len(emojis) != 5 {
			return status(400)
		}
		for _, emoji := range emojis {
			if _, err := gomoji.GetInfo(emoji); err != nil {
				return status(400)
			}
		}
		_, err := s.db.Exec(ctx, "UPDATE settings SET realmojis=$1", emojis)
		return err
	case "settings":
		return s.saveSettings(ctx, form.Get)
	default:
		return status(400)
	}
}

func (s *server) saveSettings(ctx context.Context, get func(string) string) error {
	var c communitySettings
	c.FriendsOnly = get("visibility") == "friends"
	c.Timezone = get("timezone")
	c.Registration = get("registration")
	switch c.Registration {
	case "open", "approval", "invite", "closed":
	default:
		return status(400)
	}
	for key, dst := range map[string]*int{"start": &c.Start, "end": &c.End, "window": &c.Window, "retention": &c.Retention} {
		n, err := strconv.ParseInt(get(key), 10, 32)
		if err != nil {
			return status(400)
		}
		*dst = int(n)
	}
	if c.Start < 0 || c.End > 24 || c.Start >= c.End || c.Window < 1 || c.Window > 86400 || c.Retention < 0 ||
		(!c.FriendsOnly && get("visibility") != "everyone") {
		return status(400)
	}
	return pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		var reschedule bool
		err := tx.QueryRow(ctx, `SELECT (timezone,start_hour,end_hour,window_seconds) IS DISTINCT FROM
  ($1::text,$2::integer,$3::integer,$4::integer) FROM settings
  WHERE EXISTS (SELECT FROM pg_timezone_names WHERE name=$1) FOR UPDATE`, c.Timezone, c.Start, c.End, c.Window).Scan(&reschedule)
		if errors.Is(err, pgx.ErrNoRows) {
			return status(400)
		}
		if err != nil {
			return err
		}
		_, err = tx.Exec(ctx, `UPDATE settings SET friends_only=$1,timezone=$2,start_hour=$3,end_hour=$4,
  window_seconds=$5,retention_days=$6,registration=$7`, c.FriendsOnly, c.Timezone, c.Start, c.End, c.Window, c.Retention, c.Registration)
		if err != nil || !reschedule {
			return err
		}
		_, err = tx.Exec(ctx, `DELETE FROM prompts WHERE day>($1::timestamptz AT TIME ZONE $2)::date AND start_at>$3`, s.now(), c.Timezone, s.now().Unix())
		if err != nil {
			return err
		}
		return s.scheduleDays(ctx, tx)
	})
}
