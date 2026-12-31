package main

import (
	"bufio"
	"context"
	"log"
	"net/http"
	"os"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	"golang.org/x/crypto/bcrypt"
)

type server struct {
	db      *pgxpool.Pool
	media   string
	now     func() time.Time
	uploads chan struct{}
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

var version = "dev"

func main() {
	log.Printf("ByosReal %s", version)
	ctx := context.Background()
	if os.Getenv("DATABASE_URL") == "" {
		log.Fatal("DATABASE_URL required")
	}
	db, err := pgxpool.New(ctx, os.Getenv("DATABASE_URL"))
	check(err)
	defer db.Close()
	check(migrate(ctx, db, migrations))
	if len(os.Args) == 2 && os.Args[1] == "migrate" {
		return
	}
	if len(os.Args) > 1 {
		if len(os.Args) != 3 || os.Args[1] != "create-user" || !username.MatchString(os.Args[2]) {
			log.Fatal("usage: byosreal migrate | byosreal create-user NAME < password-file")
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
	s := &server{db: db, media: setting("MEDIA_DIR", "media"), now: time.Now, uploads: make(chan struct{}, 3)}
	check(s.initializeSettings(ctx))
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
