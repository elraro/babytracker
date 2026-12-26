package auth

import (
	"context"
	"errors"
	"net/http"
	"runtime"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"babytracker/internal/apperr"
	"babytracker/internal/store"
)

const (
	joinInviteTTL        = 48 * time.Hour
	setPasswordInviteTTL = 7 * 24 * time.Hour
	// refreshGrace is how long an already-rotated refresh token may be presented again
	// (lost response on a bad connection) before it is treated as theft.
	refreshGrace = 60 * time.Second
	// Each Argon2id computation takes 19 MiB and a core for tens of milliseconds.
	maxHashSlots = 4
	hashWait     = 5 * time.Second
)

var (
	errInvalidCredentials = apperr.New(http.StatusUnauthorized, "invalid_credentials")
	errInvalidGrant       = apperr.New(http.StatusUnauthorized, "invalid_grant")
	errInviteExpired      = apperr.New(http.StatusGone, "invite_expired")
	errEmailTaken         = apperr.New(http.StatusConflict, "email_taken")
	errBusy               = apperr.New(http.StatusTooManyRequests, "rate_limited")
)

type Service struct {
	pool       *pgxpool.Pool
	issuer     *TokenIssuer
	refreshTTL time.Duration
	now        func() time.Time
	// dummyHash keeps login timing the same for unknown e-mails.
	dummyHash string
	// hashSlots bounds how many passwords are hashed at once, so that a flood of sign-ins
	// can take neither all the memory nor all the CPU.
	hashSlots chan struct{}
}

func NewService(pool *pgxpool.Pool, issuer *TokenIssuer, refreshTTL time.Duration, now func() time.Time) (*Service, error) {
	dummy, err := HashPassword(uuid.NewString())
	if err != nil {
		return nil, err
	}
	slots := min(max(1, runtime.GOMAXPROCS(0)/2), maxHashSlots)
	return &Service{
		pool: pool, issuer: issuer, refreshTTL: refreshTTL, now: now, dummyHash: dummy,
		hashSlots: make(chan struct{}, slots),
	}, nil
}

// withHashSlot runs fn, which hashes a password, when a slot is free. Never call it inside a
// transaction: the wait would hold a database connection that other requests need.
func (s *Service) withHashSlot(ctx context.Context, fn func() error) error {
	timeout := time.NewTimer(hashWait)
	defer timeout.Stop()
	select {
	case s.hashSlots <- struct{}{}:
		defer func() { <-s.hashSlots }()
		return fn()
	case <-timeout.C:
		return errBusy
	case <-ctx.Done():
		return ctx.Err()
	}
}

func (s *Service) hash(ctx context.Context, password string) (hash string, err error) {
	err = s.withHashSlot(ctx, func() error {
		hash, err = HashPassword(password)
		return err
	})
	return hash, err
}

func (s *Service) verify(ctx context.Context, hash, password string) (ok bool, err error) {
	err = s.withHashSlot(ctx, func() error {
		ok = VerifyPassword(hash, password)
		return nil
	})
	return ok, err
}

// DeviceInfo is sent by the app with every sign-in.
type DeviceInfo struct {
	ID         uuid.UUID `json:"id"`
	Name       string    `json:"name"`
	Platform   string    `json:"platform"`
	AppVersion string    `json:"app_version"`
}

func (d DeviceInfo) validate(fields map[string]string) {
	if d.ID == uuid.Nil {
		fields["device.id"] = "required"
	}
	checkLen(fields, "device.name", d.Name, 1, 100)
	checkLen(fields, "device.platform", d.Platform, 1, 30)
	checkLen(fields, "device.app_version", d.AppVersion, 1, 30)
}

// Session is the result of a successful sign-in or refresh.
type Session struct {
	AccessToken  string
	ExpiresIn    int
	RefreshToken string
	User         store.User
	Family       store.Family
}

func (s *Service) Login(ctx context.Context, email, password string, dev DeviceInfo) (Session, error) {
	fields := map[string]string{}
	dev.validate(fields)
	if len(fields) > 0 {
		return Session{}, apperr.Validation(fields)
	}
	email = NormalizeEmail(email)
	var user store.User
	err := pgx.ErrNoRows
	// An address no account can have is not worth a query, and may not even be valid text.
	if f := map[string]string{}; checkEmail(f, "email", email) {
		user, err = store.New(s.pool).GetUserByEmail(ctx, email)
	}
	if err != nil && !errors.Is(err, pgx.ErrNoRows) {
		return Session{}, err
	}
	// The same work is done whether or not the account exists.
	hash, usable := s.dummyHash, err == nil && user.PasswordHash != nil && user.DisabledAt == nil
	if usable {
		hash = *user.PasswordHash
	}
	ok, err := s.verify(ctx, hash, password)
	if err != nil {
		return Session{}, err
	}
	if !usable || !ok {
		return Session{}, errInvalidCredentials
	}
	var sess Session
	err = store.InTx(ctx, s.pool, pgx.TxOptions{}, func(q *store.Queries) error {
		current, err := lockAccount(ctx, q, user.ID, user.FamilyID)
		if err != nil {
			return err
		}
		// Changed or removed while the password was being checked.
		if current.DisabledAt != nil || current.PasswordHash == nil || *current.PasswordHash != hash {
			return errInvalidCredentials
		}
		sess, err = s.startSession(ctx, q, current, dev)
		return err
	})
	return sess, err
}

// lockAccount reads a user after taking the family's lock. Everything that signs somebody in
// or out for good, or lets somebody join, takes that lock first, so none of them can act on
// a state another one is changing.
func lockAccount(ctx context.Context, q *store.Queries, userID, familyID uuid.UUID) (store.User, error) {
	if _, err := q.LockFamily(ctx, familyID); err != nil {
		return store.User{}, err
	}
	return q.GetUser(ctx, userID)
}

// requireSignedIn refuses an access token whose session has ended. Access tokens are checked
// without the database and outlive a revocation by up to their TTL (ARCHITECTURE.md §6);
// that is not acceptable for what has an effect beyond it: inviting somebody, changing the
// password or signing devices out. The caller holds the family's lock.
func (s *Service) requireSignedIn(ctx context.Context, q *store.Queries, c Claims) error {
	ok, err := q.IsDeviceSignedIn(ctx, store.IsDeviceSignedInParams{
		DeviceID: c.DeviceID, FamilyID: c.FamilyID, UserID: c.UserID, Now: s.now(),
	})
	if err != nil {
		return err
	}
	if !ok {
		return apperr.Unauthenticated()
	}
	return nil
}

// startSession registers the device for the user and issues a fresh token pair.
func (s *Service) startSession(ctx context.Context, q *store.Queries, user store.User, dev DeviceInfo) (Session, error) {
	existing, err := q.GetDeviceByID(ctx, dev.ID)
	switch {
	case errors.Is(err, pgx.ErrNoRows):
		err = q.InsertDevice(ctx, store.InsertDeviceParams{
			ID: dev.ID, FamilyID: user.FamilyID, UserID: user.ID,
			Name: dev.Name, Platform: dev.Platform, AppVersion: dev.AppVersion,
		})
	case err != nil:
	case existing.FamilyID != user.FamilyID:
		// A device ID is bound to the family that first used it.
		return Session{}, apperr.Validation(map[string]string{"device.id": "conflict"})
	default:
		if err = q.RevokeDeviceTokens(ctx, dev.ID); err == nil {
			err = q.UpdateDeviceOnLogin(ctx, store.UpdateDeviceOnLoginParams{
				ID: dev.ID, FamilyID: user.FamilyID, UserID: user.ID,
				Name: dev.Name, Platform: dev.Platform, AppVersion: dev.AppVersion,
			})
		}
	}
	if err != nil {
		return Session{}, err
	}
	return s.issue(ctx, q, user, dev.ID)
}

func (s *Service) issue(ctx context.Context, q *store.Queries, user store.User, deviceID uuid.UUID) (Session, error) {
	sess, _, err := s.issueWithID(ctx, q, user, deviceID)
	return sess, err
}

func (s *Service) issueWithID(ctx context.Context, q *store.Queries, user store.User, deviceID uuid.UUID) (Session, uuid.UUID, error) {
	family, err := q.GetFamily(ctx, user.FamilyID)
	if err != nil {
		return Session{}, uuid.Nil, err
	}
	access, err := s.issuer.Issue(Claims{UserID: user.ID, FamilyID: user.FamilyID, DeviceID: deviceID})
	if err != nil {
		return Session{}, uuid.Nil, err
	}
	refresh, hash, err := newRefreshToken()
	if err != nil {
		return Session{}, uuid.Nil, err
	}
	id := uuid.Must(uuid.NewV7())
	err = q.InsertRefreshToken(ctx, store.InsertRefreshTokenParams{
		ID: id, DeviceID: deviceID, UserID: user.ID, TokenHash: hash, ExpiresAt: s.now().Add(s.refreshTTL),
	})
	if err != nil {
		return Session{}, uuid.Nil, err
	}
	return Session{
		AccessToken:  access,
		ExpiresIn:    int(s.issuer.TTL() / time.Second),
		RefreshToken: refresh,
		User:         user,
		Family:       family,
	}, id, nil
}

// Refresh rotates a refresh token. Presenting a token that was already rotated more than
// refreshGrace ago revokes every token of the device.
func (s *Service) Refresh(ctx context.Context, refreshToken string, deviceID uuid.UUID) (Session, error) {
	var sess Session
	reuse := false
	err := store.InTx(ctx, s.pool, pgx.TxOptions{}, func(q *store.Queries) error {
		now := s.now()
		rt, err := q.GetRefreshTokenForUpdate(ctx, hashToken(refreshToken))
		if errors.Is(err, pgx.ErrNoRows) {
			return errInvalidGrant
		}
		if err != nil {
			return err
		}
		if rt.DeviceID != deviceID || rt.RevokedAt != nil || !now.Before(rt.ExpiresAt) {
			return errInvalidGrant
		}
		if rt.UsedAt != nil && now.Sub(*rt.UsedAt) > refreshGrace {
			reuse = true
			return q.RevokeDeviceTokens(ctx, rt.DeviceID)
		}
		device, err := q.GetDeviceByID(ctx, rt.DeviceID)
		if err != nil {
			return err
		}
		user, err := q.GetUser(ctx, rt.UserID)
		if err != nil {
			return err
		}
		if device.RevokedAt != nil || user.DisabledAt != nil {
			return errInvalidGrant
		}
		var newID uuid.UUID
		if sess, newID, err = s.issueWithID(ctx, q, user, rt.DeviceID); err != nil {
			return err
		}
		if err := q.MarkRefreshTokenUsed(ctx, store.MarkRefreshTokenUsedParams{ID: rt.ID, ReplacedBy: &newID, UsedAt: now}); err != nil {
			return err
		}
		return q.TouchDevice(ctx, rt.DeviceID)
	})
	if err != nil {
		return Session{}, err
	}
	if reuse {
		return Session{}, errInvalidGrant
	}
	return sess, nil
}

func (s *Service) Logout(ctx context.Context, c Claims) error {
	return store.New(s.pool).RevokeDeviceTokens(ctx, c.DeviceID)
}

// RevokeDevice signs a device of the family out and cancels the family's pending invitation
// codes: whoever is being shut out may have made or seen one.
func (s *Service) RevokeDevice(ctx context.Context, c Claims, id uuid.UUID) error {
	return store.InTx(ctx, s.pool, pgx.TxOptions{}, func(q *store.Queries) error {
		if _, err := lockAccount(ctx, q, c.UserID, c.FamilyID); err != nil {
			return err
		}
		if err := s.requireSignedIn(ctx, q, c); err != nil {
			return err
		}
		rows, err := q.RevokeFamilyDevice(ctx, store.RevokeFamilyDeviceParams{ID: id, FamilyID: c.FamilyID})
		if err != nil {
			return err
		}
		if rows == 0 {
			return apperr.NotFound()
		}
		if err := q.RevokeDeviceTokens(ctx, id); err != nil {
			return err
		}
		return q.ExpireFamilyJoinInvites(ctx, store.ExpireFamilyJoinInvitesParams{FamilyID: c.FamilyID, Now: s.now()})
	})
}

// ChangePassword sets a new password, signs out the user's other devices and cancels the
// family's pending invitation codes.
func (s *Service) ChangePassword(ctx context.Context, c Claims, current, next string) error {
	if f := map[string]string{}; !checkPassword(f, "new_password", next) {
		return apperr.Validation(f)
	}
	user, err := store.New(s.pool).GetUser(ctx, c.UserID)
	if err != nil {
		return err
	}
	if user.PasswordHash == nil {
		return errInvalidCredentials
	}
	ok, err := s.verify(ctx, *user.PasswordHash, current)
	if err != nil {
		return err
	}
	if !ok {
		return errInvalidCredentials
	}
	hash, err := s.hash(ctx, next)
	if err != nil {
		return err
	}
	return store.InTx(ctx, s.pool, pgx.TxOptions{}, func(q *store.Queries) error {
		locked, err := lockAccount(ctx, q, c.UserID, c.FamilyID)
		if err != nil {
			return err
		}
		if err := s.requireSignedIn(ctx, q, c); err != nil {
			return err
		}
		// Changed from another phone while this one was being checked.
		if locked.PasswordHash == nil || *locked.PasswordHash != *user.PasswordHash {
			return errInvalidCredentials
		}
		if err := q.SetUserPassword(ctx, store.SetUserPasswordParams{ID: user.ID, PasswordHash: &hash}); err != nil {
			return err
		}
		if err := q.RevokeUserTokensExceptDevice(ctx, store.RevokeUserTokensExceptDeviceParams{UserID: user.ID, DeviceID: c.DeviceID}); err != nil {
			return err
		}
		return q.ExpireFamilyJoinInvites(ctx, store.ExpireFamilyJoinInvitesParams{FamilyID: c.FamilyID, Now: s.now()})
	})
}

// CreateInvite returns a single-use code another parent can redeem to join the family.
func (s *Service) CreateInvite(ctx context.Context, c Claims) (code string, expiresAt time.Time, err error) {
	code, hash, err := newInviteCode()
	if err != nil {
		return "", time.Time{}, err
	}
	expiresAt = s.now().Add(joinInviteTTL)
	err = store.InTx(ctx, s.pool, pgx.TxOptions{}, func(q *store.Queries) error {
		if _, err := lockAccount(ctx, q, c.UserID, c.FamilyID); err != nil {
			return err
		}
		if err := s.requireSignedIn(ctx, q, c); err != nil {
			return err
		}
		return q.InsertInvite(ctx, store.InsertInviteParams{
			ID: uuid.Must(uuid.NewV7()), FamilyID: c.FamilyID, CodeHash: hash,
			Purpose: "join_family", CreatedBy: &c.UserID, ExpiresAt: expiresAt,
		})
	})
	if err != nil {
		return "", time.Time{}, err
	}
	return code, expiresAt, nil
}

// RedeemInput is the body of POST /auth/invites/redeem. Email and DisplayName are only
// used by join codes; password-setup codes already identify the user.
type RedeemInput struct {
	Code        string
	Email       string
	DisplayName string
	Password    string
	Device      DeviceInfo
}

func (s *Service) RedeemInvite(ctx context.Context, in RedeemInput) (Session, error) {
	fields := map[string]string{}
	in.Device.validate(fields)
	checkPassword(fields, "password", in.Password)
	if len(fields) > 0 {
		return Session{}, apperr.Validation(fields)
	}
	codeHash := hashInviteCode(in.Code)
	// A code that cannot work is refused before the expensive part.
	found, err := store.New(s.pool).GetInvite(ctx, codeHash)
	if errors.Is(err, pgx.ErrNoRows) || (err == nil && !s.redeemable(found)) {
		return Session{}, errInviteExpired
	}
	if err != nil {
		return Session{}, err
	}
	hash, err := s.hash(ctx, in.Password)
	if err != nil {
		return Session{}, err
	}
	var sess Session
	err = store.InTx(ctx, s.pool, pgx.TxOptions{}, func(q *store.Queries) error {
		if _, err := q.LockFamily(ctx, found.FamilyID); err != nil {
			return err
		}
		inv, err := q.GetInviteForUpdate(ctx, codeHash)
		if errors.Is(err, pgx.ErrNoRows) {
			return errInviteExpired
		}
		if err != nil {
			return err
		}
		if !s.redeemable(inv) {
			return errInviteExpired
		}
		var user store.User
		if inv.Purpose == "set_password" {
			if user, err = q.GetUser(ctx, *inv.UserID); err != nil {
				return err
			}
			if user.DisabledAt != nil {
				return errInviteExpired
			}
			if err := q.SetUserPassword(ctx, store.SetUserPasswordParams{ID: user.ID, PasswordHash: &hash}); err != nil {
				return err
			}
			if err := q.RevokeUserTokens(ctx, user.ID); err != nil {
				return err
			}
		} else {
			email := NormalizeEmail(in.Email)
			name := strings.TrimSpace(in.DisplayName)
			checkEmail(fields, "email", email)
			checkLen(fields, "display_name", name, 1, 100)
			if len(fields) > 0 {
				return apperr.Validation(fields)
			}
			if _, err := q.GetUserByEmail(ctx, email); err == nil {
				return errEmailTaken
			} else if !errors.Is(err, pgx.ErrNoRows) {
				return err
			}
			user, err = q.CreateUser(ctx, store.CreateUserParams{
				ID: uuid.Must(uuid.NewV7()), FamilyID: inv.FamilyID, Email: email, DisplayName: name, PasswordHash: &hash,
			})
			if store.HasCode(err, store.CodeUniqueViolation) {
				return errEmailTaken
			}
			if err != nil {
				return err
			}
		}
		if err := q.RedeemInvite(ctx, inv.ID); err != nil {
			return err
		}
		sess, err = s.startSession(ctx, q, user, in.Device)
		return err
	})
	return sess, err
}

func (s *Service) redeemable(inv store.Invite) bool {
	return inv.RedeemedAt == nil && s.now().Before(inv.ExpiresAt)
}

// CreateFamilyInput is used by the admin CLI; there is no HTTP endpoint for it.
type CreateFamilyInput struct {
	Name        string
	Timezone    string
	Email       string
	DisplayName string
}

// CreateFamily provisions a family with its first user and returns a one-time
// password-setup code for that user.
func (s *Service) CreateFamily(ctx context.Context, in CreateFamilyInput) (store.Family, store.User, string, error) {
	fields := map[string]string{}
	in.Name, in.DisplayName, in.Email = strings.TrimSpace(in.Name), strings.TrimSpace(in.DisplayName), NormalizeEmail(in.Email)
	checkLen(fields, "name", in.Name, 1, 100)
	checkLen(fields, "display_name", in.DisplayName, 1, 100)
	checkEmail(fields, "email", in.Email)
	if !ValidTimezone(in.Timezone) {
		fields["timezone"] = "invalid"
	}
	if len(fields) > 0 {
		return store.Family{}, store.User{}, "", apperr.Validation(fields)
	}
	var (
		family store.Family
		user   store.User
		code   string
	)
	err := store.InTx(ctx, s.pool, pgx.TxOptions{}, func(q *store.Queries) error {
		var err error
		family, err = q.CreateFamily(ctx, store.CreateFamilyParams{
			ID: uuid.Must(uuid.NewV7()), Name: in.Name, Timezone: in.Timezone, SyncEpoch: uuid.New(),
		})
		if err != nil {
			return err
		}
		user, err = q.CreateUser(ctx, store.CreateUserParams{
			ID: uuid.Must(uuid.NewV7()), FamilyID: family.ID, Email: in.Email, DisplayName: in.DisplayName,
		})
		if store.HasCode(err, store.CodeUniqueViolation) {
			return errEmailTaken
		}
		if err != nil {
			return err
		}
		code, err = s.newSetPasswordInvite(ctx, q, user)
		return err
	})
	return family, user, code, err
}

// ResetPassword returns a one-time password-setup code for an existing user. The current
// password keeps working until the code is redeemed.
func (s *Service) ResetPassword(ctx context.Context, email string) (string, error) {
	var code string
	err := store.InTx(ctx, s.pool, pgx.TxOptions{}, func(q *store.Queries) error {
		user, err := q.GetUserByEmail(ctx, NormalizeEmail(email))
		if errors.Is(err, pgx.ErrNoRows) {
			return apperr.NotFound()
		}
		if err != nil {
			return err
		}
		code, err = s.newSetPasswordInvite(ctx, q, user)
		return err
	})
	return code, err
}

func (s *Service) newSetPasswordInvite(ctx context.Context, q *store.Queries, user store.User) (string, error) {
	if err := q.ExpireUserSetPasswordInvites(ctx, &user.ID); err != nil {
		return "", err
	}
	code, hash, err := newInviteCode()
	if err != nil {
		return "", err
	}
	return code, q.InsertInvite(ctx, store.InsertInviteParams{
		ID: uuid.Must(uuid.NewV7()), FamilyID: user.FamilyID, CodeHash: hash,
		Purpose: "set_password", UserID: &user.ID, ExpiresAt: s.now().Add(setPasswordInviteTTL),
	})
}

// ListMembers returns every user on the server. Operator command line only: no HTTP
// endpoint may return more than the caller's family.
func (s *Service) ListMembers(ctx context.Context) ([]store.ListAllUsersRow, error) {
	return store.New(s.pool).ListAllUsers(ctx)
}

// RemoveMember takes a user's access away: signed out everywhere, no sign-in, and no
// invitation code left that could bring them back. What they recorded stays. It is an
// operator command because members have no roles: in the app, whoever is being removed could
// remove the others first.
func (s *Service) RemoveMember(ctx context.Context, email string) error {
	return s.withMember(ctx, email, func(q *store.Queries, user store.User) error {
		now := s.now()
		if user.DisabledAt == nil {
			if err := q.SetUserDisabledAt(ctx, store.SetUserDisabledAtParams{ID: user.ID, DisabledAt: &now}); err != nil {
				return err
			}
		}
		if err := q.RevokeUserTokens(ctx, user.ID); err != nil {
			return err
		}
		if err := q.RevokeUserDevices(ctx, user.ID); err != nil {
			return err
		}
		if err := q.ExpireUserSetPasswordInvites(ctx, &user.ID); err != nil {
			return err
		}
		return q.ExpireFamilyJoinInvites(ctx, store.ExpireFamilyJoinInvitesParams{FamilyID: user.FamilyID, Now: now})
	})
}

// RestoreMember lets a removed user sign in again.
func (s *Service) RestoreMember(ctx context.Context, email string) error {
	return s.withMember(ctx, email, func(q *store.Queries, user store.User) error {
		return q.SetUserDisabledAt(ctx, store.SetUserDisabledAtParams{ID: user.ID})
	})
}

func (s *Service) withMember(ctx context.Context, email string, fn func(q *store.Queries, user store.User) error) error {
	return store.InTx(ctx, s.pool, pgx.TxOptions{}, func(q *store.Queries) error {
		user, err := q.GetUserByEmail(ctx, NormalizeEmail(email))
		if errors.Is(err, pgx.ErrNoRows) {
			return apperr.NotFound()
		}
		if err != nil {
			return err
		}
		if user, err = lockAccount(ctx, q, user.ID, user.FamilyID); err != nil {
			return err
		}
		return fn(q, user)
	})
}

// NormalizeEmail returns the form in which e-mails are stored and compared.
func NormalizeEmail(email string) string { return strings.ToLower(strings.TrimSpace(email)) }

// ValidTimezone reports whether tz is a loadable IANA zone ID.
func ValidTimezone(tz string) bool {
	if tz == "" || tz == "Local" {
		return false
	}
	_, err := time.LoadLocation(tz)
	return err == nil
}

func checkLen(fields map[string]string, key, value string, lo, hi int) {
	n := utf8.RuneCountInString(value)
	switch {
	case n == 0 && lo > 0:
		fields[key] = "required"
	case n < lo:
		fields[key] = "too_short"
	case n > hi:
		fields[key] = "too_long"
	case strings.ContainsRune(value, 0): // PostgreSQL text cannot hold it
		fields[key] = "invalid"
	}
}

func checkPassword(fields map[string]string, key, pw string) bool {
	checkLen(fields, key, pw, MinPasswordLen, MaxPasswordLen)
	return fields[key] == ""
}

func checkEmail(fields map[string]string, key, email string) bool {
	at := strings.LastIndex(email, "@")
	if email == "" {
		fields[key] = "required"
	} else if at < 1 || at == len(email)-1 || len(email) > 254 || strings.ContainsAny(email, " \t\r\n\x00") {
		fields[key] = "invalid"
	}
	return fields[key] == ""
}
