-- The hard lock (10 failures, 15 minutes) let anyone who knew an email keep its owner locked out. It becomes a
-- progressive delay: failed_logins keeps counting wrong passwords in a row and locked_until is when the next
-- attempt is allowed (a few seconds at most). Locks taken under the old rule are lifted.
UPDATE users SET failed_logins = 0, locked_until = NULL;

-- Browsers that logged in to an account before ("known devices"). Each holds a random token, stored here only as
-- its SHA-256 hash; presenting it with a login skips the account's delay (the password is still checked), so a
-- stranger's failures can't hold the owner off. A token unused for 90 days is no longer accepted.
CREATE TABLE device_tokens (
    id            UUID PRIMARY KEY,
    user_id       UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash    VARCHAR(64) NOT NULL UNIQUE,
    created_at    TIMESTAMP   NOT NULL,
    last_used_at  TIMESTAMP   NOT NULL,
    -- Wrong passwords in a row with this token; the token is revoked at the limit.
    failed_logins INT         NOT NULL DEFAULT 0
);

CREATE INDEX idx_device_tokens_user_id ON device_tokens (user_id);
CREATE INDEX idx_device_tokens_last_used_at ON device_tokens (last_used_at);
