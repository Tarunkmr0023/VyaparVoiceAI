-- VyaparVoice AI Phase 5: Purchase Order creation idempotency and Sale cancellation / reversal audit columns

ALTER TABLE purchase_orders
    ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(100),
    ADD COLUMN IF NOT EXISTS idempotency_hash VARCHAR(64);

CREATE UNIQUE INDEX IF NOT EXISTS uq_po_store_idempotency
    ON purchase_orders(store_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

ALTER TABLE sales
    ADD COLUMN IF NOT EXISTS cancelled_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS cancelled_by VARCHAR(120),
    ADD COLUMN IF NOT EXISTS cancellation_reason VARCHAR(500),
    ADD COLUMN IF NOT EXISTS reversal_idempotency_key VARCHAR(100);

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_store_reversal_idempotency
    ON sales(store_id, reversal_idempotency_key)
    WHERE reversal_idempotency_key IS NOT NULL;
