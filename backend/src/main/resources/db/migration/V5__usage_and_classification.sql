-- VyaparVoice AI Phase 4: Extended Gemini usage reconciliation, non-AI confirmation classification, and per-turn diagnostics

ALTER TABLE ai_action_logs
    ADD COLUMN IF NOT EXISTS thinking_tokens INTEGER,
    ADD COLUMN IF NOT EXISTS cached_tokens INTEGER,
    ADD COLUMN IF NOT EXISTS tool_use_prompt_tokens INTEGER,
    ADD COLUMN IF NOT EXISTS unclassified_tokens INTEGER,
    ADD COLUMN IF NOT EXISTS is_ai_action BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS turn_diagnostics_json TEXT;

-- Preserve historical deterministic REST confirmation entries as non-AI events so AI Actions counts stay accurate
UPDATE ai_action_logs
SET is_ai_action = FALSE
WHERE session_id IS NULL
  AND summary_title LIKE 'Draft Confirmed%';
