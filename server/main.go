package main

import (
	"bufio"
	"context"
	_ "embed"
	"fmt"
	"log"
	"net/http"
	"os"
	"strconv"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	"golang.org/x/crypto/bcrypt"
)

//go:embed schema.sql
var schema string

type server struct {
	db          *pgxpool.Pool
	media       string
	friendsOnly bool
	now         func() time.Time
	uploads     chan struct{}
}

func setting(key, fallback string) string {
	if value := os.Getenv(key); value != "" {
		return value
	}
	return fallback
}

func check(err error) {
	if err != nil {
		log.Fatal(err)
	}
}

func main() {
	ctx := context.Background()
	if os.Getenv("DATABASE_URL") == "" {
		log.Fatal("DATABASE_URL required")
	}
	db, err := pgxpool.New(ctx, os.Getenv("DATABASE_URL"))
	check(err)
	defer db.Close()
	_, err = db.Exec(ctx, schema)
	check(err)
	if len(os.Args) > 1 {
		if len(os.Args) != 3 || os.Args[1] != "create-user" || !username.MatchString(os.Args[2]) {
			log.Fatal("usage: byosreal create-user NAME < password-file")
		}
		scanner := bufio.NewScanner(os.Stdin)
		if !scanner.Scan() || len(scanner.Bytes()) < 12 {
			log.Fatal("expected 12 to 72 password bytes on stdin")
		}
		hash, err := bcrypt.GenerateFromPassword(scanner.Bytes(), bcrypt.DefaultCost)
		check(err)
		_, err = db.Exec(ctx, "INSERT INTO members(name,password_hash) VALUES ($1,$2)", os.Args[2], string(hash))
		check(err)
		return
	}
	friends, err := strconv.ParseBool(setting("FRIENDS_ONLY", "true"))
	check(err)
	s := &server{db, setting("MEDIA_DIR", "media"), friends, time.Now, make(chan struct{}, 3)}
	check(os.MkdirAll(s.media, 0700))
	check(s.schedule(ctx))
	go func() {
		ticker := time.NewTicker(time.Minute)
		defer ticker.Stop()
		for {
			if err := s.cleanup(ctx); err != nil {
				log.Print(err)
			}
			<-ticker.C
			if err := s.schedule(ctx); err != nil {
				log.Print(err)
			}
		}
	}()
	srv := http.Server{
		Addr: setting("LISTEN", "127.0.0.1:8080"), Handler: s.routes(),
		ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 90 * time.Second, WriteTimeout: 120 * time.Second,
		IdleTimeout: 60 * time.Second, MaxHeaderBytes: 16384,
	}
	cert, key := os.Getenv("TLS_CERT"), os.Getenv("TLS_KEY")
	if cert != "" || key != "" {
		check(srv.ListenAndServeTLS(cert, key))
	}
	check(srv.ListenAndServe())
}

func (s *server) schedule(ctx context.Context) error {
	start, e1 := strconv.Atoi(setting("START_HOUR", "9"))
	end, e2 := strconv.Atoi(setting("END_HOUR", "21"))
	window, e3 := strconv.Atoi(setting("WINDOW_SECONDS", "120"))
	if e1 != nil || e2 != nil || e3 != nil || start < 0 || end > 24 || start >= end || window < 1 {
		return fmt.Errorf("invalid prompt settings")
	}
	_, err := s.db.Exec(ctx, `
 WITH days AS (
   SELECT (now() AT TIME ZONE $1)::date + n AS day FROM generate_series(-1,30) n
 ), schedule AS MATERIALIZED (
   SELECT day,extract(epoch FROM ((day + make_interval(hours => $2::int, secs => floor(random()*$3::int))) AT TIME ZONE $1))::bigint AS start_at FROM days
   WHERE NOT EXISTS (SELECT FROM prompts WHERE prompts.day=days.day)
 )
 INSERT INTO prompts SELECT day,start_at,start_at+$4::bigint FROM schedule ON CONFLICT(day) DO NOTHING`,
		setting("TIMEZONE", "UTC"), start, (end-start)*3600, window)
	return err
}
