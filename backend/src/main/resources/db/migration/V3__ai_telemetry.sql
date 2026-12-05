-- VyaparVoice AI Phase 4: AI Telemetry Extensions (without altering V1 or V2)

ALTER TABLE ai_action_logs
    ADD COLUMN IF NOT EXISTS session_id VARCHAR(80),
    ADD COLUMN IF NOT EXISTS model_id VARCHAR(100),
    ADD COLUMN IF NOT EXISTS session_duration_ms INTEGER,
    ADD COLUMN IF NOT EXISTS first_response_latency_ms INTEGER,
    ADD COLUMN IF NOT EXISTS tool_latency_ms INTEGER,
    ADD COLUMN IF NOT EXISTS end_to_end_latency_ms INTEGER,
    ADD COLUMN IF NOT EXISTS total_tokens INTEGER,
    ADD COLUMN IF NOT EXISTS usage_available BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS cost_is_estimated BOOLEAN NOT NULL DEFAULT TRUE;

CREATE INDEX IF NOT EXISTS idx_ai_logs_store_session ON ai_action_logs(store_id, session_id);
