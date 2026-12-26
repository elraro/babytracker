package httpapi_test

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"runtime"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"

	"babytracker/internal/httpapi"
)

func redeemAs(e *env, code any, email string) (*client, int, map[string]any) {
	c := &client{e: e, email: email, deviceID: uuid.NewString()}
	status, body := c.do("POST", "/auth/invites/redeem", map[string]any{
		"code": code, "email": email, "display_name": "X", "password": testPassword, "device": device(c.deviceID),
	})
	return c, status, body
}

// An access token outlives the session by minutes. It must not be enough for anything that
// lasts longer than that.
func TestEndedSessionCannotActOnTheAccount(t *testing.T) {
	const newPassword = "another-long-password"
	for name, end := range map[string]func(e *env, owner, other *client){
		"revoked device": func(_ *env, owner, other *client) {
			if status, body := owner.do("DELETE", "/devices/"+other.deviceID, nil); status != http.StatusNoContent {
				owner.e.t.Fatalf("revoke: %d %v", status, body)
			}
		},
		"password changed on another phone": func(_ *env, owner, _ *client) {
			owner.do("POST", "/auth/password", map[string]any{"current_password": testPassword, "new_password": newPassword})
		},
		"signed out": func(_ *env, _, other *client) { other.do("POST", "/auth/logout", nil) },
		"member removed": func(e *env, _, _ *client) {
			if err := e.auth.RemoveMember(context.Background(), " A@example.com"); err != nil {
				e.t.Fatal(err)
			}
		},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			e := newEnv(t, httpapi.RateLimits{})
			owner := e.newFamily("a@example.com")
			other := e.login("a@example.com", testPassword)
			end(e, owner, other)

			status, body := other.do("POST", "/auth/invites", nil)
			expectError(t, status, body, http.StatusUnauthorized, "unauthenticated")
			status, body = other.do("DELETE", "/devices/"+owner.deviceID, nil)
			expectError(t, status, body, http.StatusUnauthorized, "unauthenticated")
			status, body = other.do("POST", "/auth/password", map[string]any{"current_password": testPassword, "new_password": "yet-another-password"})
			if status != http.StatusUnauthorized {
				t.Errorf("password change: %d %v", status, body)
			}
		})
	}
}

func TestShuttingSomebodyOutCancelsPendingInvites(t *testing.T) {
	e := newEnv(t, httpapi.RateLimits{})
	a := e.newFamily("a@example.com")
	other := e.newFamily("z@example.com")
	_, othersInvite := other.do("POST", "/auth/invites", nil)
	lost := e.login("a@example.com", testPassword)

	_, invite := lost.do("POST", "/auth/invites", nil)
	a.do("DELETE", "/devices/"+lost.deviceID, nil)
	_, status, body := redeemAs(e, invite["code"], "thief@example.com")
	expectError(t, status, body, http.StatusGone, "invite_expired")

	_, invite = a.do("POST", "/auth/invites", nil)
	if status, body := a.do("POST", "/auth/password", map[string]any{"current_password": testPassword, "new_password": "another-long-password"}); status != http.StatusNoContent {
		t.Fatalf("password: %d %v", status, body)
	}
	_, status, body = redeemAs(e, invite["code"], "thief@example.com")
	expectError(t, status, body, http.StatusGone, "invite_expired")

	// A code made afterwards works, and other families are not affected.
	_, invite = a.do("POST", "/auth/invites", nil)
	if _, status, body := redeemAs(e, invite["code"], "b@example.com"); status != http.StatusOK {
		t.Errorf("a new code: %d %v", status, body)
	}
	if _, status, body := redeemAs(e, othersInvite["code"], "y@example.com"); status != http.StatusOK {
		t.Errorf("another family's code: %d %v", status, body)
	}
}

func TestRemoveAndRestoreMember(t *testing.T) {
	e := newEnv(t, httpapi.RateLimits{})
	ctx := context.Background()
	a := e.newFamily("a@example.com")
	b := a.join("b@example.com")
	baby := b.createBaby()
	_, invite := b.do("POST", "/auth/invites", nil)
	resetCode, err := e.auth.ResetPassword(ctx, "b@example.com")
	if err != nil {
		t.Fatal(err)
	}

	if err := e.auth.RemoveMember(ctx, "b@example.com"); err != nil {
		t.Fatal(err)
	}
	anon := &client{e: e}
	status, body := anon.do("POST", "/auth/refresh", map[string]any{"refresh_token": b.refresh, "device_id": b.deviceID})
	expectError(t, status, body, http.StatusUnauthorized, "invalid_grant")
	login := map[string]any{"email": "b@example.com", "password": testPassword, "device": device(b.deviceID)}
	status, body = anon.do("POST", "/auth/login", login)
	expectError(t, status, body, http.StatusUnauthorized, "invalid_credentials")
	_, status, body = redeemAs(e, invite["code"], "b2@example.com")
	expectError(t, status, body, http.StatusGone, "invite_expired")
	_, status, body = redeemAs(e, resetCode, "")
	expectError(t, status, body, http.StatusGone, "invite_expired")
	// Nor does a reset code made after the removal bring them back.
	if resetCode, err = e.auth.ResetPassword(ctx, "b@example.com"); err != nil {
		t.Fatal(err)
	}
	_, status, body = redeemAs(e, resetCode, "")
	expectError(t, status, body, http.StatusGone, "invite_expired")

	// The other parent notices nothing, and what the removed one recorded is still there.
	if status, body := a.do("GET", "/babies/"+baby, nil); status != http.StatusOK {
		t.Errorf("the baby they created: %d %v", status, body)
	}
	if _, body := a.do("GET", "/family", nil); len(body["members"].([]any)) != 1 {
		t.Errorf("members = %v", body["members"])
	}
	if status, _ := a.do("POST", "/auth/invites", nil); status != http.StatusCreated {
		t.Errorf("the remaining parent cannot invite: %d", status)
	}
	members, err := e.auth.ListMembers(ctx)
	if err != nil || len(members) != 2 || members[0].DisabledAt != nil || members[1].DisabledAt == nil {
		t.Errorf("members = %+v, %v", members, err)
	}

	if err := e.auth.RestoreMember(ctx, "b@example.com"); err != nil {
		t.Fatal(err)
	}
	if status, body := anon.do("POST", "/auth/login", login); status != http.StatusOK {
		t.Errorf("after restoring: %d %v", status, body)
	}
	if err := e.auth.RemoveMember(ctx, "nobody@example.com"); err == nil {
		t.Error("removing an unknown member must fail")
	}
}

func TestPasswordChangeRateLimit(t *testing.T) {
	e := newEnv(t, httpapi.RateLimits{PasswordPerUser: 5})
	a := e.newFamily("a@example.com")
	z := e.newFamily("z@example.com")
	change := func(c *client, current string) (int, map[string]any) {
		return c.do("POST", "/auth/password", map[string]any{"current_password": current, "new_password": "another-long-password"})
	}
	for range 5 {
		status, body := change(a, "a-wrong-guess")
		expectError(t, status, body, http.StatusUnauthorized, "invalid_credentials")
	}
	status, body := change(a, testPassword)
	expectError(t, status, body, http.StatusTooManyRequests, "rate_limited")
	if status, body := change(z, testPassword); status != http.StatusNoContent {
		t.Errorf("another user: %d %v", status, body)
	}
	e.clock.Advance(time.Minute)
	if status, body := change(a, testPassword); status != http.StatusNoContent {
		t.Errorf("a minute later: %d %v", status, body)
	}
}

// Whatever is sent as an e-mail must not stay in memory.
func TestHugeEmailsAreNotKept(t *testing.T) {
	e := newEnv(t, httpapi.DefaultRateLimits)
	anon := &client{e: e}
	heap := func() int64 {
		runtime.GC()
		runtime.GC()
		var m runtime.MemStats
		runtime.ReadMemStats(&m)
		return int64(m.HeapAlloc) >> 20
	}
	before := heap()
	for range 3 {
		for range 20 {
			// Without a device it is refused after the limiter and before any hashing.
			status, body := anon.do("POST", "/auth/login", map[string]any{
				"email": uuid.NewString() + strings.Repeat("a", 1_000_000) + "@example.com", "password": "x",
			})
			expectError(t, status, body, http.StatusBadRequest, "validation_failed")
		}
		e.clock.Advance(time.Minute)
	}
	if grown := heap() - before; grown > 20 {
		t.Errorf("60 MB of e-mails left %d MB in memory", grown)
	}
	runtime.KeepAlive(e)
}

// PostgreSQL text cannot hold a NUL. It must be an ordinary rejection, not a failure of the
// whole batch that the phone would repeat forever.
func TestNULIsRejectedPerField(t *testing.T) {
	e := newEnv(t, httpapi.RateLimits{})
	a := e.newFamily("a@example.com")
	baby := a.createBaby()
	id := func() string { return uuid.Must(uuid.NewV7()).String() }
	noted := bottle(baby, "2026-10-08T15:32:00Z", 100)
	noted["notes"] = "a\x00b"
	medicine := map[string]any{"baby_id": baby, "type": "medication", "started_at": "2026-10-08T15:32:00Z", "timezone": "Europe/Madrid", "name": "x\x00y", "dose": "1\x00"}
	results := a.push(
		mutation("event", id(), "upsert", 0, bottle(baby, "2026-10-08T14:32:00Z", 100)),
		mutation("event", id(), "upsert", 0, noted),
		mutation("event", id(), "upsert", 0, medicine),
		mutation("baby", id(), "upsert", 0, map[string]any{"name": "V\x00", "date_of_birth": "2026-07-01", "notes": "\x00"}),
		mutation("event", id(), "upsert", 0, bottle(baby, "2026-10-08T16:32:00Z", 100)),
	)
	if results[0]["status"] != "applied" || results[4]["status"] != "applied" {
		t.Errorf("the good changes must be applied: %v, %v", results[0], results[4])
	}
	for i, keys := range map[int][]string{1: {"notes"}, 2: {"name", "dose"}, 3: {"name", "notes"}} {
		fields, _ := results[i]["fields"].(map[string]any)
		if results[i]["status"] != "rejected" || results[i]["error_code"] != "validation_failed" || len(fields) != len(keys) {
			t.Errorf("mutation %d: %v", i, results[i])
		}
		for _, key := range keys {
			if fields[key] != "invalid" {
				t.Errorf("mutation %d: %s = %v, want invalid", i, key, fields[key])
			}
		}
	}

	anon := &client{e: e}
	status, body := anon.do("POST", "/auth/login", map[string]any{"email": "a\x00@example.com", "password": testPassword, "device": device(uuid.NewString())})
	expectError(t, status, body, http.StatusUnauthorized, "invalid_credentials")
	d := device(uuid.NewString())
	d["name"] = "Pho\x00ne"
	status, body = anon.do("POST", "/auth/login", map[string]any{"email": "a@example.com", "password": testPassword, "device": d})
	expectError(t, status, body, http.StatusBadRequest, "validation_failed")
	status, body = a.do("PATCH", "/family", map[string]any{"name": "\x00"})
	expectError(t, status, body, http.StatusBadRequest, "validation_failed")
	status, body = a.do("GET", "/babies/"+baby+"/events?type=%00", nil)
	expectError(t, status, body, http.StatusBadRequest, "validation_failed")
}

func TestUnknownEntityIsNotStored(t *testing.T) {
	e := newEnv(t, httpapi.RateLimits{})
	a := e.newFamily("a@example.com")
	big := mutation(strings.Repeat("e", 900_000), uuid.NewString(), "upsert", 0, map[string]any{})
	for range 2 { // the second is a replay
		if res := a.push(big)[0]; res["status"] != "rejected" || res["error_code"] != "validation_failed" {
			t.Errorf("result = %v", res)
		}
	}
	var entity string
	if err := e.pool.QueryRow(context.Background(), "SELECT entity FROM applied_mutations").Scan(&entity); err != nil || entity != "unknown" {
		t.Errorf("stored entity = %.40q, %v", entity, err)
	}
}

func TestAILimitHoldsUnderConcurrency(t *testing.T) {
	e := newEnv(t, httpapi.RateLimits{})
	a := e.newFamily("a@example.com")
	baby := a.createBaby()
	recordSomething(a, baby, e.clock.Now())
	a.do("PATCH", "/family", map[string]any{"ai_enabled": true})
	var wg sync.WaitGroup
	for _, kind := range []string{"overview", "sleep", "feeding"} {
		for _, days := range []int{7, 14, 30} {
			for _, locale := range []string{"en", "es"} {
				wg.Go(func() {
					a.do("POST", "/ai/analyses", map[string]any{"baby_id": baby, "kind": kind, "days": days, "locale": locale})
				})
			}
		}
	}
	wg.Wait()
	if n := e.model.calls(); n != testAIDailyLimit {
		t.Errorf("18 simultaneous requests made %d provider calls, want %d", n, testAIDailyLimit)
	}
}

// One customer normally controls a whole IPv6 /64, so changing the address inside it must not
// give a fresh allowance on any endpoint that is open without a session.
func TestLimitsHoldAcrossAnIPv6Network(t *testing.T) {
	e := newEnv(t, httpapi.RateLimits{LoginPerIP: 3, LoginPerIPAndEmail: 3, RefreshPerIP: 3, RedeemPerIP: 3})
	post := func(path, network string, host int) int {
		// Another e-mail each time, or the limit per account could answer first.
		body := fmt.Sprintf(`{"email":"x%d@example.com"}`, host)
		if path == "/auth/refresh" {
			body = `{"refresh_token":"x"}`
		}
		r := httptest.NewRequest(http.MethodPost, "/api/v1"+path, strings.NewReader(body))
		r.RemoteAddr = fmt.Sprintf("[%s::%x]:1000", network, host)
		w := httptest.NewRecorder()
		e.srv.Config.Handler.ServeHTTP(w, r)
		return w.Code
	}
	for _, path := range []string{"/auth/login", "/auth/refresh", "/auth/invites/redeem"} {
		for host := 1; host <= 6; host++ {
			if limited := post(path, "2001:db8:1:2", host) == http.StatusTooManyRequests; limited != (host > 3) {
				t.Errorf("%s: request %d from the network limited = %v", path, host, limited)
			}
		}
		if post(path, "2001:db8:1:3", 1) == http.StatusTooManyRequests {
			t.Errorf("%s: another network was limited too", path)
		}
	}
}
