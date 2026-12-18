package com.vyaparvoice.purchaseorder;

import com.vyaparvoice.common.PhoneValidation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PurchaseOrderDtos {

    private PurchaseOrderDtos() {
    }

    public record SupplierResponse(
        UUID id,
        UUID storeId,
        String name,
        String contactName,
        String phone,
        String gstin,
        String address
    ) {
        public static SupplierResponse from(SupplierEntity entity) {
            return new SupplierResponse(
                entity.getId(),
                entity.getStoreId(),
                entity.getName(),
                entity.getContactName(),
                entity.getPhone(),
                entity.getGstin(),
                entity.getAddress()
            );
        }
    }

    public record CreateSupplierRequest(
        @NotBlank(message = "Supplier name is required")
        @Size(max = 160, message = "Supplier name cannot exceed 160 characters")
        String name,

        @Size(max = 120, message = "Contact name cannot exceed 120 characters")
        String contactName,

        @Pattern(
            regexp = PhoneValidation.OPTIONAL_TEN_DIGIT_REGEX,
            message = PhoneValidation.INVALID_PHONE_MESSAGE
        )
        String phone,

        @Size(max = 20, message = "GSTIN cannot exceed 20 characters")
        String gstin,

        @Size(max = 255, message = "Address cannot exceed 255 characters")
        String address
    ) {
    }

    public record UpdateSupplierRequest(
        @NotBlank(message = "Supplier name is required")
        @Size(max = 160, message = "Supplier name cannot exceed 160 characters")
        String name,

        @Size(max = 120, message = "Contact name cannot exceed 120 characters")
        String contactName,

        @Pattern(
            regexp = PhoneValidation.OPTIONAL_TEN_DIGIT_REGEX,
            message = PhoneValidation.INVALID_PHONE_MESSAGE
        )
        String phone,

        @Size(max = 20, message = "GSTIN cannot exceed 20 characters")
        String gstin,

        @Size(max = 255, message = "Address cannot exceed 255 characters")
        String address
    ) {
    }

    public record PurchaseOrderItemRequest(
        @NotNull(message = "Product ID is required")
        UUID productId,

        @NotNull(message = "Quantity is required")
        @Min(value = 1, message = "Quantity must be at least 1")
        Integer quantity,

        @DecimalMin(value = "0.01", message = "Estimated unit cost must be positive")
        BigDecimal estimatedUnitCostInr
    ) {
    }

    public record PurchaseOrderRequest(
        @NotNull(message = "Supplier ID is required")
        UUID supplierId,

        @Size(max = 1000)
        String sourceTranscript,

        @NotEmpty(message = "Purchase order must have at least one item")
        @Valid
        List<PurchaseOrderItemRequest> items
    ) {
    }

    public record PurchaseOrderItemResponse(
        UUID id,
        UUID productId,
        String productName,
        Integer quantity,
        BigDecimal estimatedUnitCostInr,
        BigDecimal lineTotalInr
    ) {
        public static PurchaseOrderItemResponse from(PurchaseOrderItemEntity entity) {
            BigDecimal lineTotal = entity.getEstimatedUnitCostInr()
                .multiply(BigDecimal.valueOf(entity.getQuantity()));
            return new PurchaseOrderItemResponse(
                entity.getId(),
                entity.getProductId(),
                entity.getProductNameSnapshot(),
                entity.getQuantity(),
                entity.getEstimatedUnitCostInr(),
                lineTotal
            );
        }
    }

    public record PurchaseOrderResponse(
        UUID id,
        UUID storeId,
        String poNumber,
        UUID supplierId,
        String supplierName,
        String status,
        BigDecimal estimatedTotalInr,
        UUID approvalRequestId,
        String approvedBy,
        Instant approvedAt,
        String rejectionReason,
        String sourceTranscript,
        List<PurchaseOrderItemResponse> items,
        Instant createdAt,
        Instant updatedAt,
        boolean duplicateReplay
    ) {
    }
}
