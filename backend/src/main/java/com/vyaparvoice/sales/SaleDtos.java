package com.vyaparvoice.sales;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SaleDtos {

    private SaleDtos() {
    }

    public record SaleItemRequest(
        UUID productId,

        @Size(max = 40)
        String sku,

        @NotNull(message = "Quantity is required")
        @Min(value = 1, message = "Quantity must be at least 1")
        Integer quantity
    ) {
    }

    public record CreateSaleRequest(
        UUID customerId,

        @Size(max = 160)
        String customerLabel,

        @NotBlank(message = "Payment mode is required")
        String paymentMode,

        String channel,

        @Size(max = 100)
        String idempotencyKey,

        @NotEmpty(message = "Sale must contain at least one item")
        @Valid
        List<SaleItemRequest> items
    ) {
    }

    public record SaleItemResponse(
        UUID id,
        UUID productId,
        String productName,
        Integer quantity,
        BigDecimal unitPriceInr,
        BigDecimal lineTotalInr
    ) {
        public static SaleItemResponse from(SaleItemEntity entity) {
            return new SaleItemResponse(
                entity.getId(),
                entity.getProductId(),
                entity.getProductNameSnapshot(),
                entity.getQuantity(),
                entity.getUnitPriceInr(),
                entity.getLineTotalInr()
            );
        }
    }

    public record SaleResponse(
        UUID id,
        UUID storeId,
        String billNumber,
        UUID customerId,
        String customerLabel,
        String paymentMode,
        String channel,
        BigDecimal totalAmountInr,
        String status,
        UUID approvalRequestId,
        List<SaleItemResponse> items,
        Instant createdAt,
        boolean duplicateReplay,
        Instant cancelledAt,
        String cancelledBy,
        String cancellationReason
    ) {
    }

    public record CancelSaleRequest(
        @NotBlank(message = "Cancellation reason is required")
        @Size(max = 500)
        String reason,

        @Size(max = 100)
        String idempotencyKey
    ) {
    }

    public record CancelSaleResponse(
        SaleResponse sale,
        boolean stockRestored,
        int restoredUnitsCount,
        BigDecimal creditReversedInr,
        BigDecimal excessPaidSettlementInr,
        String settlementNote,
        boolean duplicateReplay
    ) {
    }

    public record SaleSummaryResponse(
        long completedSalesCount,
        BigDecimal completedSalesTotalInr,
        BigDecimal upiCompletedTotalInr,
        BigDecimal cashCompletedTotalInr,
        BigDecimal udhaarCompletedTotalInr,
        long pendingApprovalCreditCount,
        BigDecimal pendingApprovalCreditTotalInr,
        BigDecimal udhaarPaymentsCollectedInr,
        BigDecimal outstandingUdhaarTotalInr,
        BigDecimal moneyCollectedTotalInr,
        long cancelledSalesCount,
        BigDecimal cancelledSalesTotalInr
    ) {
    }
}
