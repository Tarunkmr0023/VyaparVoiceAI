package com.vyaparvoice.voice;

import com.vyaparvoice.product.ProductDtos.ProductResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class VoiceProtocolDtos {

    private VoiceProtocolDtos() {
    }

    public record VoiceStatusResponse(
        boolean geminiConfigured,
        String modelId,
        int inputSampleRateHz,
        int outputSampleRateHz,
        String wsPath
    ) {
    }

    public record VoiceClientMessage(
        String type,
        String language,
        String data,
        String mimeType,
        String text,
        UUID draftId,
        UUID productId,
        String reason
    ) {
    }

    public record VoiceServerEvent(
        String type,
        String sessionId,
        String modelId,
        String storeName,
        String text,
        Boolean isFinal,
        String data,
        Integer sampleRate,
        String callId,
        String toolName,
        String status,
        Integer latencyMs,
        String summary,
        UUID draftId,
        String query,
        Integer requestedQuantity,
        String actionType,
        List<ProductResponse> matches,
        Map<String, Object> proposal,
        Boolean usageAvailable,
        Boolean modalityBreakdownAvailable,
        Integer inputTokens,
        Integer outputTokens,
        Integer totalTokens,
        Integer textInputTokens,
        Integer audioInputTokens,
        Integer textOutputTokens,
        Integer audioOutputTokens,
        Integer thinkingTokens,
        Integer cachedTokens,
        Integer toolUsePromptTokens,
        Integer unclassifiedTokens,
        Boolean costEstimateAvailable,
        String costEstimateType,
        BigDecimal estimatedCostInr,
        BigDecimal estimatedCostLowerInr,
        BigDecimal estimatedCostUpperInr,
        Integer firstResponseLatencyMs,
        Integer sessionDurationMs,
        String errorCode,
        String message,
        Boolean recoverable,
        Instant timestamp
    ) {
        public static Builder builder(String type, String sessionId) {
            return new Builder(type, sessionId);
        }

        public static final class Builder {
            private final String type;
            private final String sessionId;
            private String modelId;
            private String storeName;
            private String text;
            private Boolean isFinal;
            private String data;
            private Integer sampleRate;
            private String callId;
            private String toolName;
            private String status;
            private Integer latencyMs;
            private String summary;
            private UUID draftId;
            private String query;
            private Integer requestedQuantity;
            private String actionType;
            private List<ProductResponse> matches;
            private Map<String, Object> proposal;
            private Boolean usageAvailable;
            private Boolean modalityBreakdownAvailable;
            private Integer inputTokens;
            private Integer outputTokens;
            private Integer totalTokens;
            private Integer textInputTokens;
            private Integer audioInputTokens;
            private Integer textOutputTokens;
            private Integer audioOutputTokens;
            private Integer thinkingTokens;
            private Integer cachedTokens;
            private Integer toolUsePromptTokens;
            private Integer unclassifiedTokens;
            private Boolean costEstimateAvailable;
            private String costEstimateType;
            private BigDecimal estimatedCostInr;
            private BigDecimal estimatedCostLowerInr;
            private BigDecimal estimatedCostUpperInr;
            private Integer firstResponseLatencyMs;
            private Integer sessionDurationMs;
            private String errorCode;
            private String message;
            private Boolean recoverable;

            private Builder(String type, String sessionId) {
                this.type = type;
                this.sessionId = sessionId;
            }

            public Builder modelId(String v) { this.modelId = v; return this; }
            public Builder storeName(String v) { this.storeName = v; return this; }
            public Builder text(String v) { this.text = v; return this; }
            public Builder isFinal(Boolean v) { this.isFinal = v; return this; }
            public Builder data(String v) { this.data = v; return this; }
            public Builder sampleRate(Integer v) { this.sampleRate = v; return this; }
            public Builder callId(String v) { this.callId = v; return this; }
            public Builder toolName(String v) { this.toolName = v; return this; }
            public Builder status(String v) { this.status = v; return this; }
            public Builder latencyMs(Integer v) { this.latencyMs = v; return this; }
            public Builder summary(String v) { this.summary = v; return this; }
            public Builder draftId(UUID v) { this.draftId = v; return this; }
            public Builder query(String v) { this.query = v; return this; }
            public Builder requestedQuantity(Integer v) { this.requestedQuantity = v; return this; }
            public Builder actionType(String v) { this.actionType = v; return this; }
            public Builder matches(List<ProductResponse> v) { this.matches = v; return this; }
            public Builder proposal(Map<String, Object> v) { this.proposal = v; return this; }
            public Builder usageAvailable(Boolean v) { this.usageAvailable = v; return this; }
            public Builder modalityBreakdownAvailable(Boolean v) { this.modalityBreakdownAvailable = v; return this; }
            public Builder inputTokens(Integer v) { this.inputTokens = v; return this; }
            public Builder outputTokens(Integer v) { this.outputTokens = v; return this; }
            public Builder totalTokens(Integer v) { this.totalTokens = v; return this; }
            public Builder textInputTokens(Integer v) { this.textInputTokens = v; return this; }
            public Builder audioInputTokens(Integer v) { this.audioInputTokens = v; return this; }
            public Builder textOutputTokens(Integer v) { this.textOutputTokens = v; return this; }
            public Builder audioOutputTokens(Integer v) { this.audioOutputTokens = v; return this; }
            public Builder thinkingTokens(Integer v) { this.thinkingTokens = v; return this; }
            public Builder cachedTokens(Integer v) { this.cachedTokens = v; return this; }
            public Builder toolUsePromptTokens(Integer v) { this.toolUsePromptTokens = v; return this; }
            public Builder unclassifiedTokens(Integer v) { this.unclassifiedTokens = v; return this; }
            public Builder costEstimateAvailable(Boolean v) { this.costEstimateAvailable = v; return this; }
            public Builder costEstimateType(String v) { this.costEstimateType = v; return this; }
            public Builder estimatedCostInr(BigDecimal v) { this.estimatedCostInr = v; return this; }
            public Builder estimatedCostLowerInr(BigDecimal v) { this.estimatedCostLowerInr = v; return this; }
            public Builder estimatedCostUpperInr(BigDecimal v) { this.estimatedCostUpperInr = v; return this; }
            public Builder firstResponseLatencyMs(Integer v) { this.firstResponseLatencyMs = v; return this; }
            public Builder sessionDurationMs(Integer v) { this.sessionDurationMs = v; return this; }
            public Builder errorCode(String v) { this.errorCode = v; return this; }
            public Builder message(String v) { this.message = v; return this; }
            public Builder recoverable(Boolean v) { this.recoverable = v; return this; }

            public VoiceServerEvent build() {
                return new VoiceServerEvent(
                    type, sessionId, modelId, storeName, text, isFinal, data, sampleRate,
                    callId, toolName, status, latencyMs, summary, draftId, query,
                    requestedQuantity, actionType, matches, proposal, usageAvailable,
                    modalityBreakdownAvailable, inputTokens, outputTokens, totalTokens,
                    textInputTokens, audioInputTokens, textOutputTokens, audioOutputTokens,
                    thinkingTokens, cachedTokens, toolUsePromptTokens, unclassifiedTokens,
                    costEstimateAvailable, costEstimateType,
                    estimatedCostInr, estimatedCostLowerInr, estimatedCostUpperInr,
                    firstResponseLatencyMs, sessionDurationMs, errorCode,
                    message, recoverable, Instant.now()
                );
            }
        }
    }

    public record SelectProductRequest(UUID productId, Integer quantity, String paymentMode) {
    }

    public record ConfirmResultRequest(
        String status,
        UUID persistedEntityId,
        String summary,
        Integer endToEndLatencyMs
    ) {
    }

    public record VoiceDraftResponse(
        UUID id,
        UUID storeId,
        String actionType,
        String language,
        String rawTranscript,
        String status,
        Map<String, Object> structuredPayload,
        List<ProductResponse> clarificationOptions,
        Instant createdAt
    ) {
    }
}
