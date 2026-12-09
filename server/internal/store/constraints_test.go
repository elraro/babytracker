package store_test

import (
	"context"
	"errors"
	"testing"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgconn"

	"babytracker/internal/testutil"
)

// The CHECK constraints are the last line of defence behind syncsvc/validate.go: each
// event type accepts its own columns and refuses every other one.
func TestEventTypeConstraints(t *testing.T) {
	pool := testutil.NewPool(t)
	ctx := context.Background()
	family, user, device, baby := uuid.New(), uuid.New(), uuid.New(), uuid.New()
	setup := []struct {
		sql  string
		args []any
	}{
		{"INSERT INTO families (id, name, timezone, sync_epoch) VALUES ($1, 'F', 'Europe/Madrid', $2)", []any{family, uuid.New()}},
		{"INSERT INTO users (id, family_id, email, display_name) VALUES ($1, $2, 'p@example.com', 'P')", []any{user, family}},
		{"INSERT INTO devices (id, family_id, user_id, name, platform, app_version) VALUES ($1, $2, $3, 'd', 'android', '1')", []any{device, family, user}},
		{"INSERT INTO babies (id, family_id, name, date_of_birth, seq, created_by_user_id, created_by_device_id, updated_by_user_id, updated_by_device_id) VALUES ($1, $2, 'B', '2026-07-01', 1, $3, $4, $3, $4)", []any{baby, family, user, device}},
	}
	for _, s := range setup {
		if _, err := pool.Exec(ctx, s.sql, s.args...); err != nil {
			t.Fatal(err)
		}
	}

	const insert = `INSERT INTO events (id, family_id, baby_id, type, started_at, ended_at, timezone,
	    amount_ml, breast_side, temperature_c10, name, dose, seq,
	    created_by_user_id, created_by_device_id, updated_by_user_id, updated_by_device_id)
	  VALUES ($1, $2, $3, $4, '2026-10-08T10:00:00Z', $5, 'Europe/Madrid', $6, $7, $8, $9, $10, 1, $11, $12, $11, $12)`
	end := "2026-10-08T10:20:00Z"
	tests := []struct {
		name                string
		typ                 string
		ended               *string
		amount, temperature *int
		side, label, dose   *string
		ok                  bool
	}{
		{"breastfeed", "breastfeed", &end, nil, nil, ptr("left"), nil, nil, true},
		{"breastfeed needs a side", "breastfeed", nil, nil, nil, nil, nil, nil, false},
		{"breastfeed has no amount", "breastfeed", nil, ptr(60), nil, ptr("left"), nil, nil, false},
		{"medication", "medication", nil, nil, nil, nil, ptr("Vitamin D"), ptr("2 drops"), true},
		{"medication has no end", "medication", &end, nil, nil, nil, ptr("Vitamin D"), nil, false},
		{"temperature", "temperature", nil, nil, ptr(375), nil, nil, nil, true},
		{"temperature in range", "temperature", nil, nil, ptr(500), nil, nil, nil, false},
		{"temperature has no name", "temperature", nil, nil, ptr(375), nil, ptr("x"), nil, false},
		{"food", "food", nil, nil, nil, nil, ptr("Banana"), nil, true},
		{"food has no dose", "food", nil, nil, nil, nil, ptr("Banana"), ptr("half"), false},
		{"milestone", "milestone", nil, nil, nil, nil, ptr("Rolls over"), nil, true},
		{"vaccine needs a name", "vaccine", nil, nil, nil, nil, nil, nil, false},
		{"empty name", "vaccine", nil, nil, nil, nil, ptr(""), nil, false},
		{"bottle has no side", "bottle", nil, ptr(90), nil, ptr("left"), nil, nil, false},
		{"bottle has no name", "bottle", nil, ptr(90), nil, nil, ptr("x"), nil, false},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			_, err := pool.Exec(ctx, insert, uuid.New(), family, baby, tc.typ, tc.ended,
				tc.amount, tc.side, tc.temperature, tc.label, tc.dose, user, device)
			var pgErr *pgconn.PgError
			switch {
			case tc.ok && err != nil:
				t.Errorf("refused: %v", err)
			case !tc.ok && !(errors.As(err, &pgErr) && pgErr.Code == "23514"):
				t.Errorf("err = %v, want a check violation", err)
			}
		})
	}
}

func ptr[T any](v T) *T { return &v }
