package ai

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"babytracker/internal/apperr"
	"babytracker/internal/store"
)

const (
	limitWindow = 24 * time.Hour
	// One retry when the answer does not pass ParseAnalysis (docs/AI.md §6).
	attempts = 2
)

var (
	ErrNotConfigured = apperr.New(http.StatusForbidden, "ai_not_configured")
	ErrDisabled      = apperr.New(http.StatusForbidden, "ai_disabled")
	errRateLimited   = apperr.New(http.StatusTooManyRequests, "rate_limited")
	errUpstream      = apperr.New(http.StatusBadGateway, "ai_provider_error")
)

// Service applies the rules around a Provider: consent, a daily limit per family,
// reuse of identical answers, and validation of what comes back.
type Service struct {
	// provider is nil when the operator configured none.
	provider   Provider
	pool       *pgxpool.Pool
	q          *store.Queries
	dailyLimit int
	now        func() time.Time
	log        *slog.Logger
}

func NewService(provider Provider, pool *pgxpool.Pool, dailyLimit int, now func() time.Time, log *slog.Logger) *Service {
	return &Service{provider: provider, pool: pool, q: store.New(pool), dailyLimit: dailyLimit, now: now, log: log}
}

type Status struct {
	// Configured: the operator set up a provider. Enabled: the family switched AI on.
	Configured     bool   `json:"configured"`
	Enabled        bool   `json:"enabled"`
	Provider       string `json:"provider,omitempty"`
	Model          string `json:"model,omitempty"`
	RemainingToday int    `json:"remaining_today"`
}

func (s *Service) Status(ctx context.Context, family store.Family) (Status, error) {
	st := Status{Enabled: family.AiEnabled}
	if s.provider == nil {
		return st, nil
	}
	st.Configured, st.Provider, st.Model = true, s.provider.Name(), s.provider.Model()
	used, err := s.q.CountAICallsSince(ctx, store.CountAICallsSinceParams{FamilyID: family.ID, CreatedAt: s.now().Add(-limitWindow)})
	if err != nil {
		return Status{}, err
	}
	st.RemainingToday = max(0, s.dailyLimit-int(used))
	return st, nil
}

type AnalyzeInput struct {
	Family  store.Family
	BabyID  uuid.UUID
	UserID  uuid.UUID
	Days    int
	Locale  string
	Context Context
}

// Analyze returns an explanation of in.Context. Nothing is sent to a provider unless one
// is configured and the family enabled AI; an identical earlier question is answered
// from the database without a provider call.
func (s *Service) Analyze(ctx context.Context, in AnalyzeInput) (store.AiAnalysis, bool, error) {
	if s.provider == nil {
		return store.AiAnalysis{}, false, ErrNotConfigured
	}
	if !in.Family.AiEnabled {
		return store.AiAnalysis{}, false, ErrDisabled
	}
	contextJSON, err := json.Marshal(in.Context)
	if err != nil {
		return store.AiAnalysis{}, false, err
	}
	hash := sha256.Sum256(contextJSON)

	cached, err := s.q.FindAIAnalysis(ctx, store.FindAIAnalysisParams{
		FamilyID: in.Family.ID, ContextHash: hash[:], Locale: in.Locale,
		Provider: s.provider.Name(), Model: s.provider.Model(),
	})
	if err == nil {
		return cached, true, nil
	}
	if !errors.Is(err, pgx.ErrNoRows) {
		return store.AiAnalysis{}, false, err
	}

	analysis, err := s.ask(ctx, in.Family.ID, BuildRequest(contextJSON, in.Locale), contextJSON)
	if err != nil {
		return store.AiAnalysis{}, false, err
	}
	result, err := json.Marshal(analysis)
	if err != nil {
		return store.AiAnalysis{}, false, err
	}
	row, err := s.q.InsertAIAnalysis(ctx, store.InsertAIAnalysisParams{
		ID: uuid.Must(uuid.NewV7()), FamilyID: in.Family.ID, BabyID: in.BabyID,
		Kind: in.Context.AnalysisKind, RangeDays: int32(in.Days), Locale: in.Locale,
		Provider: s.provider.Name(), Model: s.provider.Model(), ContextHash: hash[:],
		Result: result, CreatedBy: in.UserID, CreatedAt: s.now(),
	})
	return row, false, err
}

// reserve takes one provider call from the family's daily allowance, before the call is
// made: the family's lock makes simultaneous requests see each other.
func (s *Service) reserve(ctx context.Context, familyID uuid.UUID) (uuid.UUID, error) {
	id := uuid.Must(uuid.NewV7())
	err := store.InTx(ctx, s.pool, pgx.TxOptions{}, func(q *store.Queries) error {
		if _, err := q.LockFamily(ctx, familyID); err != nil {
			return err
		}
		now := s.now()
		used, err := q.CountAICallsSince(ctx, store.CountAICallsSinceParams{FamilyID: familyID, CreatedAt: now.Add(-limitWindow)})
		if err != nil {
			return err
		}
		if int(used) >= s.dailyLimit {
			return errRateLimited
		}
		return q.InsertAICall(ctx, store.InsertAICallParams{ID: id, FamilyID: familyID, CreatedAt: now})
	})
	return id, err
}

// ask calls the provider and validates the answer, retrying once. The log line carries
// sizes and outcomes only — never the context or the answer.
func (s *Service) ask(ctx context.Context, familyID uuid.UUID, req Request, contextJSON []byte) (Analysis, error) {
	for attempt := 1; attempt <= attempts; attempt++ {
		call, err := s.reserve(ctx, familyID)
		if attempt > 1 && errors.Is(err, errRateLimited) {
			break // the first answer was refused, and there is no allowance left to retry
		}
		if err != nil {
			return Analysis{}, err
		}
		started := time.Now()
		resp, err := s.provider.Analyze(ctx, req)
		attrs := []any{
			"provider", s.provider.Name(), "model", s.provider.Model(), "attempt", attempt,
			"duration_ms", time.Since(started).Milliseconds(),
			"input_tokens", resp.InputTokens, "output_tokens", resp.OutputTokens,
		}
		if err != nil {
			// A failed call is not retried here: the SDK already retried what is retryable.
			s.log.Warn("ai call failed", append(attrs, "error", err.Error())...)
			// It gave nothing, so it does not count — unless the caller hung up: the provider
			// may have done the work, and hanging up must not be a way around the limit.
			if ctx.Err() == nil {
				if err := s.q.DeleteAICall(ctx, store.DeleteAICallParams{ID: call, FamilyID: familyID}); err != nil {
					return Analysis{}, err
				}
			}
			return Analysis{}, errUpstream
		}
		analysis, err := ParseAnalysis(resp.JSON, contextJSON)
		if err == nil {
			s.log.Info("ai call", append(attrs, "outcome", "ok")...)
			return analysis, nil
		}
		s.log.Warn("ai answer rejected", append(attrs, "reason", err.Error())...)
	}
	return Analysis{}, errUpstream
}

// List returns the most recent analyses of a baby.
func (s *Service) List(ctx context.Context, familyID, babyID uuid.UUID, limit int32) ([]store.AiAnalysis, error) {
	return s.q.ListAIAnalyses(ctx, store.ListAIAnalysesParams{FamilyID: familyID, BabyID: babyID, Limit: limit})
}
