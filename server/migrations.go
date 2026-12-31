package main

import (
	"context"
	"embed"
	"fmt"
	"io/fs"
	"strings"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

//go:embed migrations/*.sql
var migrations embed.FS

func migrate(ctx context.Context, db *pgxpool.Pool, files fs.FS) error {
	paths, err := fs.Glob(files, "migrations/*.sql")
	if err != nil {
		return err
	}
	return pgx.BeginFunc(ctx, db, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `
			SELECT pg_advisory_xact_lock(hashtextextended('byosreal migrations', 0));
			CREATE TABLE IF NOT EXISTS schema_migrations (
				version integer PRIMARY KEY CHECK (version > 0),
				applied_at timestamptz NOT NULL DEFAULT now()
			)`); err != nil {
			return err
		}
		var current, count int
		if err := tx.QueryRow(ctx, "SELECT coalesce(max(version),0), count(*) FROM schema_migrations").Scan(&current, &count); err != nil {
			return err
		}
		if current != count || current > len(paths) {
			return fmt.Errorf("unsupported migration history: %d versions up to %d", count, current)
		}
		for i, path := range paths {
			version := i + 1
			if !strings.HasPrefix(path, fmt.Sprintf("migrations/%03d_", version)) {
				return fmt.Errorf("expected migration %03d, found %s", version, path)
			}
			if version <= current {
				continue
			}
			sql, err := fs.ReadFile(files, path)
			if err != nil {
				return err
			}
			if _, err := tx.Exec(ctx, string(sql)); err != nil {
				return fmt.Errorf("%s: %w", path, err)
			}
			if _, err := tx.Exec(ctx, "INSERT INTO schema_migrations(version) VALUES ($1)", version); err != nil {
				return err
			}
		}
		return nil
	})
}
