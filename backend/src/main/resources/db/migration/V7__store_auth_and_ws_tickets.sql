-- VyaparVoice AI Store-Based Authentication and Single-Use WebSocket Tickets

ALTER TABLE stores
    ADD COLUMN IF NOT EXISTS login_email VARCHAR(160),
    ADD COLUMN IF NOT EXISTS password_hash VARCHAR(255);

CREATE UNIQUE INDEX IF NOT EXISTS uq_stores_login_email_lower
    ON stores(LOWER(login_email))
    WHERE login_email IS NOT NULL;

ALTER TABLE stores
    DROP CONSTRAINT IF EXISTS chk_stores_credentials_paired;

ALTER TABLE stores
    ADD CONSTRAINT chk_stores_credentials_paired
    CHECK (
        (login_email IS NULL AND password_hash IS NULL)
        OR (login_email IS NOT NULL AND password_hash IS NOT NULL)
    );

CREATE TABLE IF NOT EXISTS voice_ws_tickets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    ticket_hash VARCHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_voice_ws_tickets_store_expires
    ON voice_ws_tickets(store_id, expires_at);
