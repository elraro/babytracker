-- name: CreateFamily :one
INSERT INTO families (id, name, timezone, sync_epoch)
VALUES ($1, $2, $3, $4)
RETURNING *;

-- name: GetFamily :one
SELECT * FROM families WHERE id = $1;

-- name: LockFamily :one
-- Serializes all writers of one family; see docs/DATABASE.md §2.
SELECT * FROM families WHERE id = $1 FOR UPDATE;

-- name: SetFamilySyncSeq :exec
UPDATE families SET sync_seq = $2 WHERE id = $1;

-- name: UpdateFamilySettings :one
UPDATE families
SET name = $2, timezone = $3, ai_enabled = $4,
    sync_seq = $5, seq = $5, version = version + 1, updated_at = now()
WHERE id = $1
RETURNING *;

-- name: ListFamilyChanges :many
SELECT * FROM families WHERE id = $1 AND seq > $2;

-- name: CreateUser :one
INSERT INTO users (id, family_id, email, display_name, password_hash)
VALUES ($1, $2, $3, $4, $5)
RETURNING *;

-- name: GetUserByEmail :one
SELECT * FROM users WHERE email = $1;

-- name: GetUser :one
SELECT * FROM users WHERE id = $1;

-- name: ListFamilyUsers :many
SELECT * FROM users WHERE family_id = $1 AND disabled_at IS NULL ORDER BY created_at, id;

-- name: ListAllUsers :many
-- For the operator's command line only: every family on the server.
SELECT u.id, u.email, u.display_name, u.disabled_at, u.family_id, f.name AS family_name
FROM users u JOIN families f ON f.id = u.family_id
ORDER BY f.created_at, f.id, u.created_at, u.id;

-- name: SetUserDisabledAt :exec
UPDATE users SET disabled_at = $2, updated_at = now() WHERE id = $1;

-- name: SetUserPassword :exec
UPDATE users SET password_hash = $2, updated_at = now() WHERE id = $1;

-- name: GetDeviceByID :one
SELECT * FROM devices WHERE id = $1;

-- name: GetFamilyDevice :one
SELECT * FROM devices WHERE id = $1 AND family_id = $2;

-- name: InsertDevice :exec
INSERT INTO devices (id, family_id, user_id, name, platform, app_version)
VALUES ($1, $2, $3, $4, $5, $6);

-- name: UpdateDeviceOnLogin :exec
UPDATE devices
SET user_id = $3, name = $4, platform = $5, app_version = $6,
    last_seen_at = now(), revoked_at = NULL
WHERE id = $1 AND family_id = $2;

-- name: TouchDevice :exec
UPDATE devices SET last_seen_at = now() WHERE id = $1;

-- name: ListFamilyDevices :many
SELECT * FROM devices WHERE family_id = $1 ORDER BY created_at, id;

-- name: RevokeFamilyDevice :execrows
UPDATE devices SET revoked_at = COALESCE(revoked_at, now()) WHERE id = $1 AND family_id = $2;

-- name: RevokeUserDevices :exec
UPDATE devices SET revoked_at = COALESCE(revoked_at, now()) WHERE user_id = $1;

-- name: IsDeviceSignedIn :one
-- Whether an access token still stands for a live session: the member was not removed, the
-- device was not revoked, and it holds a usable refresh token (sign-out, a password change
-- on another phone and a reset all revoke it).
SELECT EXISTS (
  SELECT 1
  FROM devices d
  JOIN users u ON u.id = d.user_id
  JOIN refresh_tokens r ON r.device_id = d.id AND r.user_id = u.id
  WHERE d.id = sqlc.arg(device_id) AND d.family_id = sqlc.arg(family_id) AND u.id = sqlc.arg(user_id)
    AND d.revoked_at IS NULL AND u.disabled_at IS NULL
    AND r.revoked_at IS NULL AND r.used_at IS NULL AND r.expires_at > sqlc.arg(now)::timestamptz
);

-- name: InsertRefreshToken :exec
INSERT INTO refresh_tokens (id, device_id, user_id, token_hash, expires_at)
VALUES ($1, $2, $3, $4, $5);

-- name: GetRefreshTokenForUpdate :one
SELECT * FROM refresh_tokens WHERE token_hash = $1 FOR UPDATE;

-- name: MarkRefreshTokenUsed :exec
UPDATE refresh_tokens
SET used_at = COALESCE(used_at, sqlc.arg(used_at)::timestamptz), replaced_by = sqlc.arg(replaced_by)
WHERE id = sqlc.arg(id);

-- name: RevokeDeviceTokens :exec
UPDATE refresh_tokens SET revoked_at = now() WHERE device_id = $1 AND revoked_at IS NULL;

-- name: RevokeUserTokens :exec
UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = $1 AND revoked_at IS NULL;

-- name: RevokeUserTokensExceptDevice :exec
UPDATE refresh_tokens SET revoked_at = now()
WHERE user_id = $1 AND device_id <> $2 AND revoked_at IS NULL;

-- name: InsertInvite :exec
INSERT INTO invites (id, family_id, code_hash, purpose, user_id, created_by, expires_at)
VALUES ($1, $2, $3, $4, $5, $6, $7);

-- name: GetInvite :one
SELECT * FROM invites WHERE code_hash = $1;

-- name: GetInviteForUpdate :one
SELECT * FROM invites WHERE code_hash = $1 FOR UPDATE;

-- name: RedeemInvite :exec
UPDATE invites SET redeemed_at = now() WHERE id = $1;

-- name: ExpireFamilyJoinInvites :exec
UPDATE invites SET expires_at = sqlc.arg(now)::timestamptz
WHERE family_id = sqlc.arg(family_id) AND purpose = 'join_family'
  AND redeemed_at IS NULL AND expires_at > sqlc.arg(now)::timestamptz;

-- name: ExpireUserSetPasswordInvites :exec
UPDATE invites SET expires_at = now()
WHERE user_id = $1 AND purpose = 'set_password' AND redeemed_at IS NULL AND expires_at > now();
