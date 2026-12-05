package com.vyaparvoice.product;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ProductDtos {

    private ProductDtos() {
    }

    public record ProductResponse(
        UUID id,
        UUID storeId,
        String sku,
        String name,
        String category,
        String unitLabel,
        BigDecimal unitPriceInr,
        Integer stockQty,
        Integer reorderLevel,
        boolean lowStock,
        List<String> aliases,
        Instant updatedAt
    ) {
        public static ProductResponse from(ProductEntity entity, List<String> aliases) {
            return new ProductResponse(
                entity.getId(),
                entity.getStoreId(),
                entity.getSku(),
                entity.getName(),
                entity.getCategory(),
                entity.getUnitLabel(),
                entity.getUnitPriceInr(),
                entity.getStockQty(),
                entity.getReorderLevel(),
                entity.getStockQty() <= entity.getReorderLevel(),
                aliases,
                entity.getUpdatedAt()
            );
        }
    }

    public record ProductSearchResponse(
        String query,
        int matchCount,
        boolean requiresClarification,
        List<ProductResponse> matches
    ) {
    }

    public record StockLevelResponse(
        UUID productId,
        String sku,
        String name,
        Integer stockQty,
        Integer reorderLevel,
        boolean lowStock,
        String unitLabel
    ) {
    }

    public record CreateProductRequest(
        @NotBlank(message = "SKU is required")
        @Size(max = 40)
        String sku,

        @NotBlank(message = "Product name is required")
        @Size(max = 160)
        String name,

        @Size(max = 80)
        String category,

        @NotBlank(message = "Unit label is required")
        @Size(max = 32)
        String unitLabel,

        @NotNull(message = "Unit price is required")
        @DecimalMin(value = "0.00", message = "Unit price cannot be negative")
        BigDecimal unitPriceInr,

        @NotNull(message = "Initial stock quantity is required")
        @Min(value = 0, message = "Stock quantity cannot be negative")
        Integer stockQty,

        @NotNull(message = "Reorder level is required")
        @Min(value = 0, message = "Reorder level cannot be negative")
        Integer reorderLevel,

        List<String> aliases
    ) {
    }

    public record UpdateProductRequest(
        @NotBlank(message = "SKU is required")
        @Size(max = 40)
        String sku,

        @NotBlank(message = "Product name is required")
        @Size(max = 160)
        String name,

        @Size(max = 80)
        String category,

        @NotBlank(message = "Unit label is required")
        @Size(max = 32)
        String unitLabel,

        @NotNull(message = "Unit price is required")
        @DecimalMin(value = "0.00", message = "Unit price cannot be negative")
        BigDecimal unitPriceInr,

        @NotNull(message = "Reorder level is required")
        @Min(value = 0, message = "Reorder level cannot be negative")
        Integer reorderLevel,

        List<String> aliases
    ) {
    }

    public record StockAdjustmentRequest(
        @NotNull(message = "Quantity delta is required")
        Integer quantityDelta,

        @NotBlank(message = "Adjustment reason is required")
        @Size(max = 200)
        String reason
    ) {
    }
}
