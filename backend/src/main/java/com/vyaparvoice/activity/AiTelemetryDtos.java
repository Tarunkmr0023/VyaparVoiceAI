package com.vyaparvoice.activity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AiTelemetryDtos {

    private AiTelemetryDtos() {
    }

    public record AiTelemetryLogResponse(
        UUID id,
        UUID storeId,
        String sessionId,
        String modelId,
        String actionType,
        String summaryTitle,
        String language,
        String transcript,
        String status,
        String errorMessage,
        Integer latencyMs,
        Integer sessionDurationMs,
        Integer firstResponseLatencyMs,
        Integer toolLatencyMs,
        Integer endToEndLatencyMs,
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
        boolean isAiAction,
        String turnDiagnosticsJson,
        boolean modalityBreakdownAvailable,
        boolean usageAvailable,
        boolean costIsEstimated,
        boolean costEstimateAvailable,
        String costEstimateType,
        BigDecimal estimatedCostInr,
        BigDecimal estimatedCostLowerInr,
        BigDecimal estimatedCostUpperInr,
        Instant createdAt
    ) {
        public static AiTelemetryLogResponse from(
            AiActionLogEntity entity,
            boolean costEstimateAvailable,
            String costEstimateType,
            BigDecimal estimatedCostLowerInr,
            BigDecimal estimatedCostUpperInr
        ) {
            return new AiTelemetryLogResponse(
                entity.getId(),
                entity.getStoreId(),
                entity.getSessionId(),
                entity.getModelId(),
                entity.getActionType(),
                entity.getSummaryTitle(),
                entity.getLanguage(),
                entity.getTranscript(),
                entity.getStatus(),
                entity.getErrorMessage(),
                entity.getLatencyMs(),
                entity.getSessionDurationMs(),
                entity.getFirstResponseLatencyMs(),
                entity.getToolLatencyMs(),
                entity.getEndToEndLatencyMs(),
                entity.getInputTokens(),
                entity.getOutputTokens(),
                entity.getTotalTokens(),
                entity.getTextInputTokens(),
                entity.getAudioInputTokens(),
                entity.getTextOutputTokens(),
                entity.getAudioOutputTokens(),
                entity.getThinkingTokens(),
                entity.getCachedTokens(),
                entity.getToolUsePromptTokens(),
                entity.getUnclassifiedTokens(),
                entity.isAiAction(),
                entity.getTurnDiagnosticsJson(),
                entity.isModalityBreakdownAvailable(),
                entity.isUsageAvailable(),
                entity.isCostIsEstimated(),
                costEstimateAvailable,
                costEstimateType,
                entity.getEstimatedCostInr(),
                estimatedCostLowerInr,
                estimatedCostUpperInr,
                entity.getCreatedAt()
            );
        }
    }

    public record PricingRatesResponse(
        BigDecimal textInputUsdPer1mTokens,
        BigDecimal audioInputUsdPer1mTokens,
        BigDecimal textOutputUsdPer1mTokens,
        BigDecimal audioOutputUsdPer1mTokens,
        BigDecimal usdToInr,
        boolean usdToInrIsConfigurableAssumption,
        String billingTier,
        String pricingSourceNote
    ) {
    }

    public record AiTelemetrySummaryResponse(
        boolean geminiConfigured,
        String configuredModelId,
        long totalActions,
        long nonAiEventCount,
        long successCount,
        long failedCount,
        long usageAvailableCount,
        long modalityBreakdownAvailableCount,
        Integer measuredAvgFirstResponseLatencyMs,
        Integer measuredAvgToolLatencyMs,
        Integer measuredAvgEndToEndLatencyMs,
        Long totalInputTokens,
        Long totalOutputTokens,
        Long totalTokens,
        Long totalTextInputTokens,
        Long totalAudioInputTokens,
        Long totalTextOutputTokens,
        Long totalAudioOutputTokens,
        Long totalThinkingTokens,
        Long totalCachedTokens,
        Long totalToolUsePromptTokens,
        Long totalUnclassifiedTokens,
        boolean costEstimateAvailable,
        String costEstimateType,
        BigDecimal estimatedTotalCostInr,
        BigDecimal estimatedCostLowerInr,
        BigDecimal estimatedCostUpperInr,
        PricingRatesResponse pricingRates,
        List<AiTelemetryLogResponse> recentLogs
    ) {
    }
}
