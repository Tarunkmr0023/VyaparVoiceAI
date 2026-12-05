package com.vyaparvoice.store;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class StoreDtos {

    private StoreDtos() {
    }

    public record StoreResponse(
        UUID id,
        String name,
        String ownerName,
        String loginEmail,
        String preferredLanguage,
        BigDecimal poApprovalLimitInr,
        BigDecimal defaultCreditLimitInr,
        String poConfirmationPolicy,
        Instant createdAt,
        Instant updatedAt
    ) {
        public StoreResponse(
            UUID id,
            String name,
            String ownerName,
            String preferredLanguage,
            BigDecimal poApprovalLimitInr,
            BigDecimal defaultCreditLimitInr,
            String poConfirmationPolicy,
            Instant createdAt,
            Instant updatedAt
        ) {
            this(
                id,
                name,
                ownerName,
                null,
                preferredLanguage,
                poApprovalLimitInr,
                defaultCreditLimitInr,
                poConfirmationPolicy,
                createdAt,
                updatedAt
            );
        }

        public static StoreResponse from(StoreEntity entity) {
            return new StoreResponse(
                entity.getId(),
                entity.getName(),
                entity.getOwnerName(),
                entity.getLoginEmail(),
                entity.getPreferredLanguage(),
                entity.getPoApprovalLimitInr(),
                entity.getDefaultCreditLimitInr(),
                entity.getPoConfirmationPolicy(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
            );
        }
    }

    public record UpdateStoreRequest(
        @NotBlank(message = "Store name is required")
        @Size(max = 120)
        String name,

        @NotBlank(message = "Owner name is required")
        @Size(max = 120)
        String ownerName,

        @NotBlank(message = "Preferred language is required")
        String preferredLanguage,

        @NotNull(message = "Purchase approval threshold is required")
        @DecimalMin(value = "0.00", message = "Purchase approval threshold cannot be negative")
        BigDecimal poApprovalLimitInr,

        @NotNull(message = "Default credit limit is required")
        @DecimalMin(value = "0.00", message = "Default credit limit cannot be negative")
        BigDecimal defaultCreditLimitInr,

        String poConfirmationPolicy
    ) {
    }
}
