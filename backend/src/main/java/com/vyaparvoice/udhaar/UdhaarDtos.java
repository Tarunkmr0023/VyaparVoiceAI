package com.vyaparvoice.udhaar;

import com.vyaparvoice.common.PhoneValidation;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class UdhaarDtos {

    private UdhaarDtos() {
    }

    public record CustomerResponse(
        UUID id,
        UUID storeId,
        String name,
        String shopName,
        String phone,
        BigDecimal creditLimitInr,
        BigDecimal currentBalanceInr,
        boolean nearLimit,
        Instant lastPaidAt,
        Instant updatedAt
    ) {
        public static CustomerResponse from(CustomerEntity entity) {
            boolean nearLimit = entity.getCreditLimitInr().compareTo(BigDecimal.ZERO) > 0
                && entity.getCurrentBalanceInr()
                    .compareTo(entity.getCreditLimitInr().multiply(new BigDecimal("0.85"))) >= 0;
            return new CustomerResponse(
                entity.getId(),
                entity.getStoreId(),
                entity.getName(),
                entity.getShopName(),
                entity.getPhone(),
                entity.getCreditLimitInr(),
                entity.getCurrentBalanceInr(),
                nearLimit,
                entity.getLastPaidAt(),
                entity.getUpdatedAt()
            );
        }
    }

    public record BalanceResponse(
        UUID customerId,
        String customerName,
        String shopName,
        BigDecimal currentBalanceInr,
        BigDecimal ledgerComputedBalanceInr,
        BigDecimal creditLimitInr,
        BigDecimal availableCreditInr,
        boolean reconciled
    ) {
    }

    public record LedgerEntryResponse(
        UUID id,
        UUID storeId,
        UUID customerId,
        String entryType,
        BigDecimal amountInr,
        BigDecimal balanceAfterInr,
        String paymentMode,
        UUID saleId,
        String note,
        Instant createdAt
    ) {
        public static LedgerEntryResponse from(UdhaarLedgerEntryEntity entity) {
            return new LedgerEntryResponse(
                entity.getId(),
                entity.getStoreId(),
                entity.getCustomerId(),
                entity.getEntryType(),
                entity.getAmountInr(),
                entity.getBalanceAfterInr(),
                entity.getPaymentMode(),
                entity.getSaleId(),
                entity.getNote(),
                entity.getCreatedAt()
            );
        }
    }

    public record CreateCustomerRequest(
        @NotBlank(message = "Customer name is required")
        @Size(max = 120, message = "Customer name cannot exceed 120 characters")
        String name,

        @Size(max = 160, message = "Shop name cannot exceed 160 characters")
        String shopName,

        @Pattern(
            regexp = PhoneValidation.OPTIONAL_TEN_DIGIT_REGEX,
            message = PhoneValidation.INVALID_PHONE_MESSAGE
        )
        String phone,

        @DecimalMin(value = "0.00", message = "Credit limit cannot be negative")
        BigDecimal creditLimitInr
    ) {
    }

    public record UpdateCustomerRequest(
        @NotBlank(message = "Customer name is required")
        @Size(max = 120, message = "Customer name cannot exceed 120 characters")
        String name,

        @Size(max = 160, message = "Shop name cannot exceed 160 characters")
        String shopName,

        @Pattern(
            regexp = PhoneValidation.OPTIONAL_TEN_DIGIT_REGEX,
            message = PhoneValidation.INVALID_PHONE_MESSAGE
        )
        String phone,

        @NotNull(message = "Credit limit is required")
        @DecimalMin(value = "0.00", message = "Credit limit cannot be negative")
        BigDecimal creditLimitInr
    ) {
    }

    public record RecordCreditRequest(
        @NotNull(message = "Credit amount is required")
        @DecimalMin(value = "0.01", message = "Credit amount must be greater than zero")
        BigDecimal amountInr,

        @Size(max = 255)
        String note,

        @Size(max = 100)
        String idempotencyKey
    ) {
    }

    public record RecordPaymentRequest(
        @NotNull(message = "Payment amount is required")
        @DecimalMin(value = "0.01", message = "Payment amount must be greater than zero")
        BigDecimal amountInr,

        @Size(max = 20)
        String paymentMode,

        @Size(max = 255)
        String note,

        @Size(max = 100)
        String idempotencyKey
    ) {
    }

    public record PaymentReceiptResponse(
        UUID transactionId,
        UUID customerId,
        String customerName,
        String shopName,
        BigDecimal previousOutstanding,
        BigDecimal paymentAmount,
        BigDecimal remainingOutstanding,
        String paymentMode,
        Instant createdAt,
        boolean duplicateReplay
    ) {
    }

    public record CreditResponse(
        String status,
        UUID transactionId,
        UUID approvalRequestId,
        UUID customerId,
        String customerName,
        BigDecimal previousOutstanding,
        BigDecimal creditAmount,
        BigDecimal remainingOutstanding,
        BigDecimal creditLimitInr,
        Instant createdAt
    ) {
    }
}
