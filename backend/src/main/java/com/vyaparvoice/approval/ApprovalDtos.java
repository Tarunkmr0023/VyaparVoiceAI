package com.vyaparvoice.approval;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class ApprovalDtos {

    private ApprovalDtos() {
    }

    public record ApprovalResponse(
        UUID id,
        UUID storeId,
        String requestType,
        UUID referenceId,
        String title,
        String subtitle,
        BigDecimal amountInr,
        BigDecimal limitInr,
        String voiceTranscript,
        String status,
        String decidedBy,
        String decisionReason,
        Instant decidedAt,
        Instant createdAt
    ) {
        public static ApprovalResponse from(ApprovalRequestEntity entity) {
            return new ApprovalResponse(
                entity.getId(),
                entity.getStoreId(),
                entity.getRequestType(),
                entity.getReferenceId(),
                entity.getTitle(),
                entity.getSubtitle(),
                entity.getAmountInr(),
                entity.getLimitInr(),
                entity.getVoiceTranscript(),
                entity.getStatus(),
                entity.getDecidedBy(),
                entity.getDecisionReason(),
                entity.getDecidedAt(),
                entity.getCreatedAt()
            );
        }
    }

    public record ApproveRequest(
        @Size(max = 500)
        String reason
    ) {
    }

    public record RejectRequest(
        @NotBlank(message = "Rejection reason is required")
        @Size(max = 500)
        String reason
    ) {
    }
}
