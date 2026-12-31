package main

import (
	"context"
	"net/url"
	"strconv"
	"strings"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

const adminPageSize = 25

type adminList[T any] struct {
	Items    []T
	Previous string
	Next     string
}

func adminFilters(query url.Values) url.Values {
	filters := url.Values{}
	if view := query.Get("view"); view == "members" || view == "moderation" {
		filters.Set("view", view)
	}
	if search := strings.TrimSpace(query.Get("q")); search != "" && len(search) <= 160 {
		filters.Set("q", search)
	}
	for _, key := range []string{"members", "pending", "posts", "replies", "invitations", "excuses"} {
		n, err := strconv.ParseUint(query.Get(key), 10, 24)
		if err == nil && n > 1 {
			filters.Set(key, strconv.FormatUint(n, 10))
		}
	}
	return filters
}

func adminRows[T any](ctx context.Context, db *pgxpool.Pool, filters url.Values, key, query string) (adminList[T], error) {
	var list adminList[T]
	page, _ := strconv.Atoi(filters.Get(key))
	page = max(1, page)
	rows, err := db.Query(ctx, query, filters.Get("q"), adminPageSize+1, (page-1)*adminPageSize)
	if err != nil {
		return list, err
	}
	items, err := pgx.CollectRows(rows, pgx.RowToStructByPos[T])
	if err != nil {
		return list, err
	}
	link := func(n int) string {
		params := adminFilters(filters)
		params.Set(key, strconv.Itoa(n))
		return "/admin?" + params.Encode() + "#" + key
	}
	if page > 1 {
		list.Previous = link(page - 1)
	}
	if len(items) > adminPageSize {
		list.Next = link(page + 1)
		items = items[:adminPageSize]
	}
	list.Items = items
	return list, nil
}
