-- name: CountTokens :one
SELECT count(*) FROM mcp_tokens WHERE user_id = sqlc.arg(user_id);

-- name: CreateToken :one
INSERT INTO mcp_tokens (token_hash, user_id, name, created_at) VALUES (sqlc.arg(token_hash), sqlc.arg(user_id), sqlc.arg(name), sqlc.arg(now))
RETURNING id, created_at;

-- name: ListTokens :many
SELECT id, name, created_at, last_used_at, CAST(client_id IS NOT NULL AS BOOLEAN) AS signed_in
FROM mcp_tokens WHERE user_id = sqlc.arg(user_id) ORDER BY id;

-- name: DeleteToken :execrows
DELETE FROM mcp_tokens WHERE user_id = sqlc.arg(user_id) AND id = sqlc.arg(id);

-- name: UseToken :one
UPDATE mcp_tokens SET last_used_at = sqlc.arg(now)
WHERE token_hash = sqlc.arg(token_hash) AND (expires_at IS NULL OR expires_at > sqlc.arg(now))
RETURNING user_id;

-- name: RegisterClient :exec
INSERT INTO mcp_clients (client_id, name, redirect_uris, created_at)
VALUES (sqlc.arg(client_id), sqlc.arg(name), sqlc.arg(redirect_uris), sqlc.arg(now));

-- name: GetClient :one
SELECT name, redirect_uris FROM mcp_clients WHERE client_id = sqlc.arg(client_id);

-- name: DeleteExpiredCodes :exec
DELETE FROM mcp_auth_codes WHERE expires_at < sqlc.arg(now);

-- name: CreateCode :exec
INSERT INTO mcp_auth_codes (code_hash, client_id, user_id, redirect_uri, code_challenge, expires_at)
VALUES (sqlc.arg(code_hash), sqlc.arg(client_id), sqlc.arg(user_id), sqlc.arg(redirect_uri), sqlc.arg(code_challenge), sqlc.arg(expires_at));

-- name: TakeCode :one
DELETE FROM mcp_auth_codes WHERE code_hash = sqlc.arg(code_hash) AND expires_at > sqlc.arg(now)
RETURNING client_id, user_id, redirect_uri, code_challenge;

-- name: Connect :exec
INSERT INTO mcp_tokens (token_hash, user_id, name, client_id, expires_at, refresh_hash, created_at)
VALUES (sqlc.arg(token_hash), sqlc.arg(user_id), sqlc.arg(name), sqlc.arg(client_id), sqlc.arg(expires_at), sqlc.arg(refresh_hash), sqlc.arg(now));

-- name: Refresh :execrows
UPDATE mcp_tokens SET token_hash = sqlc.arg(token_hash), refresh_hash = sqlc.arg(refresh_hash), expires_at = sqlc.arg(expires_at)
WHERE refresh_hash = sqlc.arg(old_refresh_hash) AND client_id = sqlc.arg(client_id);
