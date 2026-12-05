package com.vyaparvoice.activity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ai_action_logs")
public class AiActionLogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @NotNull
    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "session_id", length = 80)
    private String sessionId;

    @Column(name = "model_id", length = 100)
    private String modelId;

    @NotBlank
    @Column(name = "action_type", nullable = false, length = 40)
    private String actionType;

    @NotBlank
    @Column(name = "summary_title", nullable = false, length = 160)
    private String summaryTitle;

    @NotBlank
    @Column(name = "language", nullable = false, length = 20)
    private String language;

    @Column(name = "transcript", columnDefinition = "text")
    private String transcript;

    @NotBlank
    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    @Column(name = "latency_ms")
    private Integer latencyMs;

    @Column(name = "session_duration_ms")
    private Integer sessionDurationMs;

    @Column(name = "first_response_latency_ms")
    private Integer firstResponseLatencyMs;

    @Column(name = "tool_latency_ms")
    private Integer toolLatencyMs;

    @Column(name = "end_to_end_latency_ms")
    private Integer endToEndLatencyMs;

    @Column(name = "input_tokens")
    private Integer inputTokens;

    @Column(name = "output_tokens")
    private Integer outputTokens;

    @Column(name = "total_tokens")
    private Integer totalTokens;

    @Column(name = "text_input_tokens")
    private Integer textInputTokens;

    @Column(name = "audio_input_tokens")
    private Integer audioInputTokens;

    @Column(name = "text_output_tokens")
    private Integer textOutputTokens;

    @Column(name = "audio_output_tokens")
    private Integer audioOutputTokens;

    @Column(name = "thinking_tokens")
    private Integer thinkingTokens;

    @Column(name = "cached_tokens")
    private Integer cachedTokens;

    @Column(name = "tool_use_prompt_tokens")
    private Integer toolUsePromptTokens;

    @Column(name = "unclassified_tokens")
    private Integer unclassifiedTokens;

    @Column(name = "is_ai_action", nullable = false)
    private boolean isAiAction = true;

    @Column(name = "turn_diagnostics_json", columnDefinition = "text")
    private String turnDiagnosticsJson;

    @Column(name = "modality_breakdown_available", nullable = false)
    private boolean modalityBreakdownAvailable = false;

    @Column(name = "usage_available", nullable = false)
    private boolean usageAvailable = false;

    @Column(name = "cost_is_estimated", nullable = false)
    private boolean costIsEstimated = true;

    @Column(name = "estimated_cost_inr", precision = 10, scale = 4)
    private BigDecimal estimatedCostInr;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public void setStoreId(UUID storeId) {
        this.storeId = storeId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public String getModelId() {
        return modelId;
    }

    public void setModelId(String modelId) {
        this.modelId = modelId;
    }

    public String getActionType() {
        return actionType;
    }

    public void setActionType(String actionType) {
        this.actionType = actionType;
    }

    public String getSummaryTitle() {
        return summaryTitle;
    }

    public void setSummaryTitle(String summaryTitle) {
        this.summaryTitle = summaryTitle;
    }

    public String getLanguage() {
        return language;
    }

    public void setLanguage(String language) {
        this.language = language;
    }

    public String getTranscript() {
        return transcript;
    }

    public void setTranscript(String transcript) {
        this.transcript = transcript;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public Integer getLatencyMs() {
        return latencyMs;
    }

    public void setLatencyMs(Integer latencyMs) {
        this.latencyMs = latencyMs;
    }

    public Integer getSessionDurationMs() {
        return sessionDurationMs;
    }

    public void setSessionDurationMs(Integer sessionDurationMs) {
        this.sessionDurationMs = sessionDurationMs;
    }

    public Integer getFirstResponseLatencyMs() {
        return firstResponseLatencyMs;
    }

    public void setFirstResponseLatencyMs(Integer firstResponseLatencyMs) {
        this.firstResponseLatencyMs = firstResponseLatencyMs;
    }

    public Integer getToolLatencyMs() {
        return toolLatencyMs;
    }

    public void setToolLatencyMs(Integer toolLatencyMs) {
        this.toolLatencyMs = toolLatencyMs;
    }

    public Integer getEndToEndLatencyMs() {
        return endToEndLatencyMs;
    }

    public void setEndToEndLatencyMs(Integer endToEndLatencyMs) {
        this.endToEndLatencyMs = endToEndLatencyMs;
    }

    public Integer getInputTokens() {
        return inputTokens;
    }

    public void setInputTokens(Integer inputTokens) {
        this.inputTokens = inputTokens;
    }

    public Integer getOutputTokens() {
        return outputTokens;
    }

    public void setOutputTokens(Integer outputTokens) {
        this.outputTokens = outputTokens;
    }

    public Integer getTotalTokens() {
        return totalTokens;
    }

    public void setTotalTokens(Integer totalTokens) {
        this.totalTokens = totalTokens;
    }

    public Integer getTextInputTokens() {
        return textInputTokens;
    }

    public void setTextInputTokens(Integer textInputTokens) {
        this.textInputTokens = textInputTokens;
    }

    public Integer getAudioInputTokens() {
        return audioInputTokens;
    }

    public void setAudioInputTokens(Integer audioInputTokens) {
        this.audioInputTokens = audioInputTokens;
    }

    public Integer getTextOutputTokens() {
        return textOutputTokens;
    }

    public void setTextOutputTokens(Integer textOutputTokens) {
        this.textOutputTokens = textOutputTokens;
    }

    public Integer getAudioOutputTokens() {
        return audioOutputTokens;
    }

    public void setAudioOutputTokens(Integer audioOutputTokens) {
        this.audioOutputTokens = audioOutputTokens;
    }

    public Integer getThinkingTokens() {
        return thinkingTokens;
    }

    public void setThinkingTokens(Integer thinkingTokens) {
        this.thinkingTokens = thinkingTokens;
    }

    public Integer getCachedTokens() {
        return cachedTokens;
    }

    public void setCachedTokens(Integer cachedTokens) {
        this.cachedTokens = cachedTokens;
    }

    public Integer getToolUsePromptTokens() {
        return toolUsePromptTokens;
    }

    public void setToolUsePromptTokens(Integer toolUsePromptTokens) {
        this.toolUsePromptTokens = toolUsePromptTokens;
    }

    public Integer getUnclassifiedTokens() {
        return unclassifiedTokens;
    }

    public void setUnclassifiedTokens(Integer unclassifiedTokens) {
        this.unclassifiedTokens = unclassifiedTokens;
    }

    public boolean isAiAction() {
        return isAiAction;
    }

    public void setAiAction(boolean aiAction) {
        isAiAction = aiAction;
    }

    public String getTurnDiagnosticsJson() {
        return turnDiagnosticsJson;
    }

    public void setTurnDiagnosticsJson(String turnDiagnosticsJson) {
        this.turnDiagnosticsJson = turnDiagnosticsJson;
    }

    public boolean isModalityBreakdownAvailable() {
        return modalityBreakdownAvailable;
    }

    public void setModalityBreakdownAvailable(boolean modalityBreakdownAvailable) {
        this.modalityBreakdownAvailable = modalityBreakdownAvailable;
    }

    public boolean isUsageAvailable() {
        return usageAvailable;
    }

    public void setUsageAvailable(boolean usageAvailable) {
        this.usageAvailable = usageAvailable;
    }

    public boolean isCostIsEstimated() {
        return costIsEstimated;
    }

    public void setCostIsEstimated(boolean costIsEstimated) {
        this.costIsEstimated = costIsEstimated;
    }

    public BigDecimal getEstimatedCostInr() {
        return estimatedCostInr;
    }

    public void setEstimatedCostInr(BigDecimal estimatedCostInr) {
        this.estimatedCostInr = estimatedCostInr;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
