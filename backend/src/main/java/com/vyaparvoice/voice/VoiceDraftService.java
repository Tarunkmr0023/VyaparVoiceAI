package com.vyaparvoice.voice;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.activity.AiTelemetryService;
import com.vyaparvoice.common.BusinessConflictException;
import com.vyaparvoice.common.BusinessValidationException;
import com.vyaparvoice.common.ResourceNotFoundException;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.UnauthorizedAccessException;
import com.vyaparvoice.product.ProductDtos.ProductResponse;
import com.vyaparvoice.product.ProductService;
import com.vyaparvoice.store.StoreRepository;
import com.vyaparvoice.voice.VoiceProtocolDtos.ConfirmResultRequest;
import com.vyaparvoice.voice.VoiceProtocolDtos.SelectProductRequest;
import com.vyaparvoice.voice.VoiceProtocolDtos.VoiceDraftResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class VoiceDraftService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<ProductResponse>> PRODUCT_LIST_TYPE = new TypeReference<>() {};

    private final VoiceDraftRepository voiceDraftRepository;
    private final ProductService productService;
    private final ActivityService activityService;
    private final AiTelemetryService aiTelemetryService;
    private final VoiceProperties voiceProperties;
    private final StoreRepository storeRepository;
    private final ObjectMapper objectMapper;

    public VoiceDraftService(
        VoiceDraftRepository voiceDraftRepository,
        ProductService productService,
        ActivityService activityService,
        AiTelemetryService aiTelemetryService,
        VoiceProperties voiceProperties,
        StoreRepository storeRepository,
        ObjectMapper objectMapper
    ) {
        this.voiceDraftRepository = voiceDraftRepository;
        this.productService = productService;
        this.activityService = activityService;
        this.aiTelemetryService = aiTelemetryService;
        this.voiceProperties = voiceProperties;
        this.storeRepository = storeRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public VoiceDraftEntity saveDraft(
        StoreContext ctx,
        UUID existingDraftId,
        String actionType,
        String language,
        String rawTranscript,
        Map<String, Object> structuredPayload,
        List<ProductResponse> clarificationOptions,
        String status
    ) {
        requireActiveStore(ctx);
        VoiceDraftEntity entity;
        if (existingDraftId != null) {
            entity = voiceDraftRepository.findByIdAndStoreId(existingDraftId, ctx.storeId())
                .orElseGet(VoiceDraftEntity::new);
        } else {
            entity = new VoiceDraftEntity();
        }
        entity.setStoreId(ctx.storeId());
        entity.setActionType(actionType);
        entity.setLanguage(StringUtils.hasText(language) ? language : "hinglish");
        entity.setRawTranscript(StringUtils.hasText(rawTranscript) ? rawTranscript : "Voice conversation");
        entity.setStructuredPayloadJson(toJson(structuredPayload));
        entity.setClarificationOptionsJson(
            clarificationOptions != null && !clarificationOptions.isEmpty() ? toJson(clarificationOptions) : null
        );
        entity.setStatus(status);
        entity.setExpiresAt(Instant.now().plus(30, ChronoUnit.MINUTES));
        return voiceDraftRepository.save(entity);
    }

    @Transactional(readOnly = true)
    public VoiceDraftResponse getDraft(StoreContext ctx, UUID draftId) {
        VoiceDraftEntity entity = getStoreDraftOrThrow(ctx.storeId(), draftId);
        return toResponse(entity);
    }

    @Transactional(readOnly = true)
    public List<VoiceDraftResponse> listPendingDrafts(StoreContext ctx) {
        Instant now = Instant.now();
        return voiceDraftRepository
            .findByStoreIdAndStatusInOrderByCreatedAtDesc(ctx.storeId(), List.of("READY", "NEEDS_CLARIFICATION"))
            .stream()
            .filter(d -> d.getExpiresAt() == null || d.getExpiresAt().isAfter(now))
            .map(this::toResponse)
            .toList();
    }

    @Transactional
    public VoiceDraftResponse selectProductVariant(StoreContext ctx, UUID draftId, SelectProductRequest request) {
        requireActiveStore(ctx);
        if (request.productId() == null) {
            throw new BusinessValidationException("MISSING_PRODUCT_ID", "productId is required");
        }

        VoiceDraftEntity entity = getStoreDraftOrThrow(ctx.storeId(), draftId);
        if ("CONFIRMED".equals(entity.getStatus()) || "CANCELLED".equals(entity.getStatus())) {
            throw new BusinessConflictException(
                "DRAFT_FINALIZED",
                "Cannot modify draft in status " + entity.getStatus()
            );
        }

        ProductResponse product = productService.getProduct(ctx, request.productId());
        Map<String, Object> payload = fromJson(entity.getStructuredPayloadJson(), MAP_TYPE);
        int requestedQty = request.quantity() != null && request.quantity() > 0
            ? request.quantity()
            : extractInt(payload.get("requestedQuantity"), 1);

        if (product.stockQty() < requestedQty) {
            throw new BusinessConflictException(
                "INSUFFICIENT_STOCK",
                "Insufficient stock for " + product.name() + ": requested " + requestedQty
                    + ", available " + product.stockQty()
            );
        }

        String paymentMode = StringUtils.hasText(request.paymentMode())
            ? request.paymentMode().trim().toUpperCase()
            : String.valueOf(payload.getOrDefault("paymentMode", "UPI"));

        Map<String, Object> updatedPayload = new LinkedHashMap<>();
        updatedPayload.put("kind", "SALE");
        updatedPayload.put("draftId", entity.getId().toString());
        updatedPayload.put("idempotencyKey", "voice-sale-" + UUID.randomUUID());
        updatedPayload.put("sourceLabel", "Voice Assistant (\"" + entity.getRawTranscript() + "\")");
        updatedPayload.put("customerLabel", payload.getOrDefault("customerLabel", "Walk-in Customer"));
        if (payload.get("customerId") != null) {
            updatedPayload.put("customerId", payload.get("customerId"));
        }
        updatedPayload.put("paymentMode", paymentMode);
        updatedPayload.put("items", List.of(Map.of(
            "productId", product.id().toString(),
            "sku", product.sku(),
            "productName", product.name(),
            "unitLabel", product.unitLabel(),
            "quantity", requestedQty,
            "unitPriceInr", product.unitPriceInr()
        )));
        updatedPayload.put(
            "estimatedTotalInr",
            product.unitPriceInr().multiply(BigDecimal.valueOf(requestedQty))
        );
        updatedPayload.put("returnTo", "/voice");

        entity.setActionType("SALE");
        entity.setStructuredPayloadJson(toJson(updatedPayload));
        entity.setClarificationOptionsJson(null);
        entity.setStatus("READY");
        VoiceDraftEntity saved = voiceDraftRepository.save(entity);

        activityService.recordSuccess(
            ctx,
            "CLARIFICATION_RESOLVED",
            "VOICE_DRAFT",
            saved.getId(),
            "Selected variant " + product.name() + " x" + requestedQty + " for voice draft"
        );

        return toResponse(saved);
    }

    private static final java.util.Set<String> CONFIRMED_STATES = java.util.Set.of(
        "CONFIRMED", "COMPLETED", "PENDING_APPROVAL", "APPROVED"
    );
    private static final java.util.Set<String> TERMINAL_REJECTED_STATES = java.util.Set.of(
        "CANCELLED", "REJECTED"
    );

    @Transactional
    public VoiceDraftResponse recordConfirmationResult(
        StoreContext ctx,
        UUID draftId,
        ConfirmResultRequest request
    ) {
        requireActiveStore(ctx);
        VoiceDraftEntity entity = getStoreDraftLockedOrThrow(ctx.storeId(), draftId);
        if (TERMINAL_REJECTED_STATES.contains(entity.getStatus())) {
            throw new BusinessConflictException(
                "DRAFT_FINALIZED",
                "Cannot confirm draft in terminal status " + entity.getStatus()
            );
        }
        // Idempotent guard: already finalized drafts return existing state without duplicate audit logs or AI telemetry.
        if (CONFIRMED_STATES.contains(entity.getStatus())) {
            return toResponse(entity);
        }

        String nextStatus = StringUtils.hasText(request.status())
            ? request.status().trim().toUpperCase()
            : "CONFIRMED";
        entity.setStatus(nextStatus);
        VoiceDraftEntity saved = voiceDraftRepository.save(entity);

        activityService.recordSuccess(
            ctx,
            "VOICE_DRAFT_CONFIRMED",
            "VOICE_DRAFT",
            saved.getId(),
            StringUtils.hasText(request.summary())
                ? request.summary().trim()
                : "Confirmed voice draft (" + saved.getActionType() + ") -> " + nextStatus
        );

        return toResponse(saved);
    }

    @Transactional
    public VoiceDraftResponse cancelDraft(StoreContext ctx, UUID draftId, String reason) {
        requireActiveStore(ctx);
        VoiceDraftEntity entity = getStoreDraftLockedOrThrow(ctx.storeId(), draftId);
        if (CONFIRMED_STATES.contains(entity.getStatus())) {
            throw new BusinessConflictException("DRAFT_ALREADY_CONFIRMED", "Confirmed draft cannot be cancelled");
        }
        if ("CANCELLED".equals(entity.getStatus())) {
            return toResponse(entity);
        }
        entity.setStatus("CANCELLED");
        VoiceDraftEntity saved = voiceDraftRepository.save(entity);

        activityService.recordSuccess(
            ctx,
            "VOICE_DRAFT_CANCELLED",
            "VOICE_DRAFT",
            saved.getId(),
            "Cancelled voice draft (" + saved.getActionType() + ")"
                + (StringUtils.hasText(reason) ? ": " + reason.trim() : "")
        );
        return toResponse(saved);
    }

    private void requireActiveStore(StoreContext ctx) {
        if (ctx == null || ctx.storeId() == null || !storeRepository.existsById(ctx.storeId())) {
            throw new UnauthorizedAccessException("INVALID_STORE_SESSION", "Authenticated store no longer exists");
        }
    }

    public VoiceDraftResponse toResponse(VoiceDraftEntity entity) {
        Map<String, Object> payload = fromJson(entity.getStructuredPayloadJson(), MAP_TYPE);
        List<ProductResponse> options = StringUtils.hasText(entity.getClarificationOptionsJson())
            ? fromJson(entity.getClarificationOptionsJson(), PRODUCT_LIST_TYPE)
            : List.of();
        return new VoiceDraftResponse(
            entity.getId(),
            entity.getStoreId(),
            entity.getActionType(),
            entity.getLanguage(),
            entity.getRawTranscript(),
            entity.getStatus(),
            payload,
            options,
            entity.getCreatedAt()
        );
    }

    private VoiceDraftEntity getStoreDraftOrThrow(UUID storeId, UUID draftId) {
        return voiceDraftRepository.findByIdAndStoreId(draftId, storeId)
            .orElseThrow(() -> new ResourceNotFoundException("VOICE_DRAFT_NOT_FOUND", "Voice draft not found: " + draftId));
    }

    private VoiceDraftEntity getStoreDraftLockedOrThrow(UUID storeId, UUID draftId) {
        return voiceDraftRepository.findByIdAndStoreIdForUpdate(draftId, storeId)
            .orElseThrow(() -> new ResourceNotFoundException("VOICE_DRAFT_NOT_FOUND", "Voice draft not found: " + draftId));
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize voice draft JSON", ex);
        }
    }

    private <T> T fromJson(String json, TypeReference<T> ref) {
        try {
            return objectMapper.readValue(json, ref);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse voice draft JSON", ex);
        }
    }

    private int extractInt(Object val, int fallback) {
        if (val instanceof Number n) {
            return Math.max(1, n.intValue());
        }
        return fallback;
    }
}
