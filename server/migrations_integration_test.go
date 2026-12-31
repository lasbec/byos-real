//go:build integration

package main

import (
	"testing"
	"testing/fstest"
)

func TestMigrationAdoptsLegacyDatabase(t *testing.T) {
	ctx := t.Context()
	db := emptyDatabase(t)
	legacy, err := migrations.ReadFile("migrations/001_initial.sql")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(ctx, string(legacy)); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(ctx, `
		INSERT INTO members(name,password_hash) VALUES ('alice','hash');
		INSERT INTO prompts VALUES (current_date,1,2);
		INSERT INTO posts(id,author,prompt,late) VALUES ('00000000-0000-0000-0000-000000000001','alice',1,false);
		INSERT INTO selfies VALUES ('alice',1,'00000000-0000-0000-0000-000000000002')`); err != nil {
		t.Fatal(err)
	}
	for range 2 {
		if err := migrate(ctx, db, migrations); err != nil {
			t.Fatal(err)
		}
	}
	var preserved bool
	err = db.QueryRow(ctx, `
		SELECT EXISTS (
			SELECT FROM members m JOIN posts p ON p.author=m.name JOIN selfies s ON s.member=m.name
			WHERE m.password_hash='hash' AND p.id='00000000-0000-0000-0000-000000000001'
			AND s.id='00000000-0000-0000-0000-000000000002'
		) AND NOT EXISTS (SELECT FROM pending_deletions)
		AND EXISTS (SELECT FROM schema_migrations WHERE version=1)`).Scan(&preserved)
	if err != nil || !preserved {
		t.Fatalf("legacy data or version missing: %v", err)
	}
}

func TestMigrationRollbackAndConcurrentRetry(t *testing.T) {
	ctx := t.Context()
	db := emptyDatabase(t)
	files := fstest.MapFS{
		"migrations/001_create.sql": {Data: []byte("CREATE TABLE example (value int)")},
		"migrations/002_insert.sql": {Data: []byte("INSERT INTO example VALUES (1)")},
		"migrations/003_fail.sql":   {Data: []byte("UPDATE example SET value=1/0")},
	}
	if err := migrate(ctx, db, files); err == nil {
		t.Fatal("expected failure")
	}
	var rolledBack bool
	err := db.QueryRow(ctx, "SELECT to_regclass('example') IS NULL AND to_regclass('schema_migrations') IS NULL").Scan(&rolledBack)
	if err != nil || !rolledBack {
		t.Fatalf("partial migration: %v", err)
	}
	delete(files, "migrations/003_fail.sql")
	results := make(chan error, 4)
	for range cap(results) {
		go func() { results <- migrate(ctx, db, files) }()
	}
	for range cap(results) {
		if err := <-results; err != nil {
			t.Error(err)
		}
	}
	var rows, versions int
	err = db.QueryRow(ctx, "SELECT count(*), (SELECT count(*) FROM schema_migrations) FROM example").Scan(&rows, &versions)
	if err != nil || rows != 1 || versions != 2 {
		t.Fatalf("rows %d versions %d: %v", rows, versions, err)
	}
	delete(files, "migrations/002_insert.sql")
	if err := migrate(ctx, db, files); err == nil {
		t.Fatal("accepted a newer schema")
	}
}
