package com.vyaparvoice.activity;

import com.vyaparvoice.activity.AiTelemetryDtos.AiTelemetryLogResponse;
import com.vyaparvoice.activity.AiTelemetryDtos.AiTelemetrySummaryResponse;
import com.vyaparvoice.activity.AiTelemetryDtos.PricingRatesResponse;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.voice.VoiceProperties;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class AiTelemetryService {

    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");

    private final AiActionLogRepository aiActionLogRepository;
    private final VoiceProperties voiceProperties;

    public AiTelemetryService(AiActionLogRepository aiActionLogRepository, VoiceProperties voiceProperties) {
        this.aiActionLogRepository = aiActionLogRepository;
        this.voiceProperties = voiceProperties;
    }

    @Transactional
    public AiActionLogEntity recordTelemetry(
        StoreContext ctx,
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
        Integer totalTokens
    ) {
        return recordTelemetry(
            ctx, sessionId, modelId, actionType, summaryTitle, language, transcript, status, errorMessage,
            latencyMs, sessionDurationMs, firstResponseLatencyMs, toolLatencyMs, endToEndLatencyMs,
            inputTokens, outputTokens, totalTokens, null, null, null, null, null, null, null, null, null, true, false
        );
    }

    @Transactional
    public AiActionLogEntity recordTelemetry(
        StoreContext ctx,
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
        String turnDiagnosticsJson,
        boolean isAiAction,
        boolean modalityBreakdownAvailable
    ) {
        boolean hasUsage = inputTokens != null || outputTokens != null || totalTokens != null || modalityBreakdownAvailable;
        BigDecimal estimatedCostInr = hasUsage && modalityBreakdownAvailable
            ? calculateModalityCostInr(
                textInputTokens,
                audioInputTokens,
                textOutputTokens,
                audioOutputTokens,
                thinkingTokens,
                toolUsePromptTokens,
                totalTokens
            )
            : null;

        AiActionLogEntity log = new AiActionLogEntity();
        log.setStoreId(ctx.storeId());
        log.setSessionId(sessionId);
        log.setModelId(modelId);
        log.setActionType(actionType);
        log.setSummaryTitle(truncate(summaryTitle, 160));
        log.setLanguage(StringUtils.hasText(language) ? language : "hinglish");
        log.setTranscript(transcript);
        log.setStatus(status);
        log.setErrorMessage(truncate(errorMessage, 500));
        log.setLatencyMs(latencyMs);
        log.setSessionDurationMs(sessionDurationMs);
        log.setFirstResponseLatencyMs(firstResponseLatencyMs);
        log.setToolLatencyMs(toolLatencyMs);
        log.setEndToEndLatencyMs(endToEndLatencyMs);
        log.setInputTokens(inputTokens);
        log.setOutputTokens(outputTokens);
        log.setTotalTokens(totalTokens);
        log.setTextInputTokens(textInputTokens);
        log.setAudioInputTokens(audioInputTokens);
        log.setTextOutputTokens(textOutputTokens);
        log.setAudioOutputTokens(audioOutputTokens);
        log.setThinkingTokens(thinkingTokens);
        log.setCachedTokens(cachedTokens);
        log.setToolUsePromptTokens(toolUsePromptTokens);
        log.setUnclassifiedTokens(unclassifiedTokens);
        log.setAiAction(isAiAction);
        log.setTurnDiagnosticsJson(turnDiagnosticsJson);
        log.setModalityBreakdownAvailable(modalityBreakdownAvailable);
        log.setUsageAvailable(hasUsage);
        log.setCostIsEstimated(true);
        log.setEstimatedCostInr(estimatedCostInr);
        return aiActionLogRepository.save(log);
    }

    /**
     * Computes estimated cost in INR using modality-specific Gemini Live pricing.
     * Never applies one generic rate across all modalities: callers must pass per-modality token counts.
     */
    public BigDecimal calculateModalityCostInr(
        Integer textInputTokens,
        Integer audioInputTokens,
        Integer textOutputTokens,
        Integer audioOutputTokens
    ) {
        return calculateModalityCostInr(
            textInputTokens,
            audioInputTokens,
            textOutputTokens,
            audioOutputTokens,
            null,
            null,
            null
        );
    }

    public BigDecimal calculateModalityCostInr(
        Integer textInputTokens,
        Integer audioInputTokens,
        Integer textOutputTokens,
        Integer audioOutputTokens,
        Integer thinkingTokens,
        Integer toolUsePromptTokens,
        Integer totalTokens
    ) {
        if (textInputTokens == null && audioInputTokens == null && textOutputTokens == null && audioOutputTokens == null) {
            return null;
        }
        int baseTextIn = textInputTokens != null ? textInputTokens : 0;
        int baseAudioIn = audioInputTokens != null ? audioInputTokens : 0;
        int baseTextOut = textOutputTokens != null ? textOutputTokens : 0;
        int baseAudioOut = audioOutputTokens != null ? audioOutputTokens : 0;
        int thinking = thinkingTokens != null ? thinkingTokens : 0;
        int toolUse = toolUsePromptTokens != null ? toolUsePromptTokens : 0;

        int knownModalitySum = baseTextIn + baseAudioIn + baseTextOut + baseAudioOut;
        int headroom = totalTokens != null
            ? Math.max(0, totalTokens - knownModalitySum)
            : (thinking + toolUse);

        // Allocate tool-use text and thinking tokens only from unallocated headroom to prevent double-counting.
        int extraToolTextIn = Math.min(toolUse, headroom);
        int extraThinkingTextOut = Math.min(thinking, Math.max(0, headroom - extraToolTextIn));

        VoiceProperties.Pricing pricing = voiceProperties.getPricing();
        BigDecimal textInUsd = BigDecimal.valueOf(baseTextIn + extraToolTextIn)
            .multiply(pricing.getTextInputUsdPer1mTokens())
            .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        BigDecimal audioInUsd = BigDecimal.valueOf(baseAudioIn)
            .multiply(pricing.getAudioInputUsdPer1mTokens())
            .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        BigDecimal textOutUsd = BigDecimal.valueOf(baseTextOut + extraThinkingTextOut)
            .multiply(pricing.getTextOutputUsdPer1mTokens())
            .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        BigDecimal audioOutUsd = BigDecimal.valueOf(baseAudioOut)
            .multiply(pricing.getAudioOutputUsdPer1mTokens())
            .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);

        return textInUsd.add(audioInUsd).add(textOutUsd).add(audioOutUsd)
            .multiply(pricing.getUsdToInr())
            .setScale(4, RoundingMode.HALF_UP);
    }

    public record CostEstimate(
        boolean available,
        String estimateType,
        BigDecimal exactCostInr,
        BigDecimal lowerCostInr,
        BigDecimal upperCostInr
    ) {
        public static CostEstimate unavailable() {
            return new CostEstimate(false, "UNAVAILABLE", null, null, null);
        }
    }

    /**
     * Computes exact modality-weighted cost when modality breakdown is complete,
     * or conservative lower/upper range bounds when only aggregate input/output counts exist.
     * Never falsifies stored tokens or treats missing modality breakdown as zero.
     */
    public CostEstimate estimateSessionCost(
        Integer inputTokens,
        Integer outputTokens,
        Integer totalTokens,
        Integer textInputTokens,
        Integer audioInputTokens,
        Integer textOutputTokens,
        Integer audioOutputTokens,
        Integer thinkingTokens,
        Integer toolUsePromptTokens,
        boolean usageAvailable,
        boolean modalityBreakdownAvailable
    ) {
        if (!usageAvailable) {
            return CostEstimate.unavailable();
        }
        boolean hasAnyCount = (inputTokens != null && inputTokens > 0)
            || (outputTokens != null && outputTokens > 0)
            || (totalTokens != null && totalTokens > 0);
        if (!hasAnyCount) {
            return CostEstimate.unavailable();
        }

        if (modalityBreakdownAvailable) {
            BigDecimal exact = calculateModalityCostInr(
                textInputTokens,
                audioInputTokens,
                textOutputTokens,
                audioOutputTokens,
                thinkingTokens,
                toolUsePromptTokens,
                totalTokens
            );
            if (exact != null) {
                return new CostEstimate(true, "EXACT", exact, exact, exact);
            }
        }

        VoiceProperties.Pricing pricing = voiceProperties.getPricing();
        int effectiveIn;
        int effectiveOut;
        if (inputTokens != null || outputTokens != null) {
            effectiveIn = inputTokens != null ? Math.max(0, inputTokens) : 0;
            effectiveOut = outputTokens != null ? Math.max(0, outputTokens) : 0;
            if (effectiveOut == 0 && totalTokens != null && totalTokens > effectiveIn) {
                effectiveOut = totalTokens - effectiveIn;
            } else if (totalTokens != null && thinkingTokens != null && thinkingTokens > 0
                && totalTokens >= effectiveIn + effectiveOut + thinkingTokens) {
                effectiveOut += thinkingTokens;
            }
        } else {
            // Only totalTokens is available: lower bound treats all as cheapest input; upper bound treats all as highest output.
            int total = Math.max(0, totalTokens);
            BigDecimal lowerUsd = BigDecimal.valueOf(total)
                .multiply(pricing.getTextInputUsdPer1mTokens())
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
            BigDecimal upperUsd = BigDecimal.valueOf(total)
                .multiply(pricing.getAudioOutputUsdPer1mTokens())
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
            return new CostEstimate(
                true,
                "RANGE",
                null,
                lowerUsd.multiply(pricing.getUsdToInr()).setScale(4, RoundingMode.HALF_UP),
                upperUsd.multiply(pricing.getUsdToInr()).setScale(4, RoundingMode.HALF_UP)
            );
        }

        BigDecimal lowerUsd = BigDecimal.valueOf(effectiveIn)
            .multiply(pricing.getTextInputUsdPer1mTokens())
            .add(BigDecimal.valueOf(effectiveOut).multiply(pricing.getTextOutputUsdPer1mTokens()))
            .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);

        BigDecimal upperUsd = BigDecimal.valueOf(effectiveIn)
            .multiply(pricing.getAudioInputUsdPer1mTokens())
            .add(BigDecimal.valueOf(effectiveOut).multiply(pricing.getAudioOutputUsdPer1mTokens()))
            .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);

        BigDecimal lowerInr = lowerUsd.multiply(pricing.getUsdToInr()).setScale(4, RoundingMode.HALF_UP);
        BigDecimal upperInr = upperUsd.multiply(pricing.getUsdToInr()).setScale(4, RoundingMode.HALF_UP);
        return new CostEstimate(true, "RANGE", null, lowerInr, upperInr);
    }

    public CostEstimate estimateEntityCost(AiActionLogEntity entity) {
        if (!entity.isAiAction()) {
            return CostEstimate.unavailable();
        }
        return estimateSessionCost(
            entity.getInputTokens(),
            entity.getOutputTokens(),
            entity.getTotalTokens(),
            entity.getTextInputTokens(),
            entity.getAudioInputTokens(),
            entity.getTextOutputTokens(),
            entity.getAudioOutputTokens(),
            entity.getThinkingTokens(),
            entity.getToolUsePromptTokens(),
            entity.isUsageAvailable(),
            entity.isModalityBreakdownAvailable()
        );
    }

    @Transactional(readOnly = true)
    public AiTelemetrySummaryResponse getSummary(StoreContext ctx) {
        List<AiActionLogEntity> allLogs = aiActionLogRepository.findByStoreIdOrderByCreatedAtDesc(ctx.storeId());
        List<AiActionLogEntity> aiLogs = allLogs.stream().filter(AiActionLogEntity::isAiAction).toList();
        long nonAiEventCount = allLogs.size() - aiLogs.size();

        List<AiActionLogEntity> recentEntities = aiActionLogRepository
            .findByStoreIdOrderByCreatedAtDesc(ctx.storeId(), PageRequest.of(0, 25))
            .getContent();

        long successCount = aiLogs.stream().filter(l -> "SUCCESS".equalsIgnoreCase(l.getStatus())).count();
        long failedCount = aiLogs.stream().filter(l -> "FAILED".equalsIgnoreCase(l.getStatus())).count();
        long usageAvailableCount = aiLogs.stream().filter(AiActionLogEntity::isUsageAvailable).count();
        long modalityAvailableCount = aiLogs.stream().filter(AiActionLogEntity::isModalityBreakdownAvailable).count();

        Integer avgFirstResponse = averageInt(
            aiLogs.stream().map(AiActionLogEntity::getFirstResponseLatencyMs).filter(Objects::nonNull).toList()
        );
        Integer avgToolLatency = averageInt(
            aiLogs.stream().map(AiActionLogEntity::getToolLatencyMs).filter(Objects::nonNull).toList()
        );
        Integer avgEndToEnd = averageInt(
            aiLogs.stream().map(AiActionLogEntity::getEndToEndLatencyMs).filter(Objects::nonNull).toList()
        );

        // Return null (unavailable) rather than fabricating 0 when Gemini did not report usage metadata
        Long sumInputTokens = usageAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getInputTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;
        Long sumOutputTokens = usageAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getOutputTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;
        Long sumTotalTokens = usageAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getTotalTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;

        Long sumTextIn = modalityAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getTextInputTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;
        Long sumAudioIn = modalityAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getAudioInputTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;
        Long sumTextOut = modalityAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getTextOutputTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;
        Long sumAudioOut = modalityAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getAudioOutputTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;
        Long sumThinking = usageAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getThinkingTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;
        Long sumCached = usageAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getCachedTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;
        Long sumToolUse = usageAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getToolUsePromptTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;
        Long sumUnclassified = usageAvailableCount > 0
            ? aiLogs.stream().map(AiActionLogEntity::getUnclassifiedTokens).filter(Objects::nonNull).mapToLong(Integer::longValue).sum()
            : null;

        // Interval aggregation across AI sessions: [exact, exact] for EXACT sessions, [lower, upper] for RANGE sessions.
        BigDecimal sumLowerInr = BigDecimal.ZERO;
        BigDecimal sumUpperInr = BigDecimal.ZERO;
        long costBearingCount = 0;
        boolean anyRangeSession = false;

        for (AiActionLogEntity log : aiLogs) {
            CostEstimate est = estimateEntityCost(log);
            if (est.available()) {
                costBearingCount++;
                sumLowerInr = sumLowerInr.add(est.lowerCostInr());
                sumUpperInr = sumUpperInr.add(est.upperCostInr());
                if ("RANGE".equals(est.estimateType())) {
                    anyRangeSession = true;
                }
            }
        }

        boolean aggregateCostAvailable = costBearingCount > 0;
        String aggregateCostType = !aggregateCostAvailable
            ? "UNAVAILABLE"
            : (anyRangeSession ? "RANGE" : "EXACT");
        BigDecimal aggregateExactCostInr = ("EXACT".equals(aggregateCostType)) ? sumLowerInr : null;
        BigDecimal aggregateLowerInr = aggregateCostAvailable ? sumLowerInr : null;
        BigDecimal aggregateUpperInr = aggregateCostAvailable ? sumUpperInr : null;

        VoiceProperties.Pricing pricing = voiceProperties.getPricing();
        String tier = StringUtils.hasText(voiceProperties.getBillingTier())
            ? voiceProperties.getBillingTier().trim().toUpperCase()
            : "STANDARD_PAID";

        List<AiTelemetryLogResponse> logResponses = recentEntities.stream()
            .map(entity -> {
                CostEstimate est = estimateEntityCost(entity);
                return AiTelemetryLogResponse.from(
                    entity,
                    est.available(),
                    est.estimateType(),
                    est.lowerCostInr(),
                    est.upperCostInr()
                );
            })
            .toList();

        return new AiTelemetrySummaryResponse(
            StringUtils.hasText(voiceProperties.getApiKey()),
            voiceProperties.getModel(),
            aiLogs.size(),
            nonAiEventCount,
            successCount,
            failedCount,
            usageAvailableCount,
            modalityAvailableCount,
            avgFirstResponse,
            avgToolLatency,
            avgEndToEnd,
            sumInputTokens,
            sumOutputTokens,
            sumTotalTokens,
            sumTextIn,
            sumAudioIn,
            sumTextOut,
            sumAudioOut,
            sumThinking,
            sumCached,
            sumToolUse,
            sumUnclassified,
            aggregateCostAvailable,
            aggregateCostType,
            aggregateExactCostInr,
            aggregateLowerInr,
            aggregateUpperInr,
            new PricingRatesResponse(
                pricing.getTextInputUsdPer1mTokens(),
                pricing.getAudioInputUsdPer1mTokens(),
                pricing.getTextOutputUsdPer1mTokens(),
                pricing.getAudioOutputUsdPer1mTokens(),
                pricing.getUsdToInr(),
                true,
                tier,
                "Google Gemini Developer API Standard Paid Tier rates for " + voiceProperties.getModel()
                    + " (verified 2026-12); configurable estimate, not billing."
            ),
            logResponses
        );
    }

    private Integer averageInt(List<Integer> values) {
        if (values.isEmpty()) {
            return null;
        }
        long sum = 0;
        for (Integer v : values) {
            sum += v;
        }
        return (int) Math.round((double) sum / values.size());
    }

    private String truncate(String val, int max) {
        if (val == null) {
            return null;
        }
        return val.length() <= max ? val : val.substring(0, max - 3) + "...";
    }
}
