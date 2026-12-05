-- VyaparVoice AI Phase 4 Cost Optimization: Modality-specific AI usage columns

ALTER TABLE ai_action_logs
    ADD COLUMN IF NOT EXISTS text_input_tokens INTEGER,
    ADD COLUMN IF NOT EXISTS audio_input_tokens INTEGER,
    ADD COLUMN IF NOT EXISTS text_output_tokens INTEGER,
    ADD COLUMN IF NOT EXISTS audio_output_tokens INTEGER,
    ADD COLUMN IF NOT EXISTS modality_breakdown_available BOOLEAN NOT NULL DEFAULT FALSE;
