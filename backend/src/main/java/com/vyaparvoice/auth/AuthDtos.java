package com.vyaparvoice.auth;

import com.vyaparvoice.store.StoreDtos.StoreResponse;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterStoreRequest(
        @NotBlank(message = "Store name is required")
        @Size(max = 120, message = "Store name must be at most 120 characters")
        String storeName,

        @NotBlank(message = "Owner name is required")
        @Size(max = 120, message = "Owner name must be at most 120 characters")
        String ownerName,

        @NotBlank(message = "Email is required")
        @Email(message = "Enter a valid email address")
        @Size(max = 160, message = "Email must be at most 160 characters")
        String email,

        @NotBlank(message = "Password is required")
        @Size(min = 8, max = 128, message = "Password must be between 8 and 128 characters")
        String password,

        String preferredLanguage,

        @DecimalMin(value = "0.00", message = "PO approval limit cannot be negative")
        BigDecimal poApprovalLimitInr,

        @DecimalMin(value = "0.00", message = "Default credit limit cannot be negative")
        BigDecimal defaultCreditLimitInr,

        String poConfirmationPolicy
    ) {
        public RegisterStoreRequest {
            storeName = storeName == null ? null : storeName.trim();
            ownerName = ownerName == null ? null : ownerName.trim();
            email = email == null ? null : email.trim();
        }
    }

    public record LoginRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Enter a valid email address")
        String email,

        @NotBlank(message = "Password is required")
        String password
    ) {
        public LoginRequest {
            email = email == null ? null : email.trim();
        }
    }

    public record AuthResponse(
        String accessToken,
        String tokenType,
        long expiresInSeconds,
        Instant expiresAt,
        StoreResponse store
    ) {
    }

    public record LogoutResponse(
        boolean loggedOut,
        String message
    ) {
    }

    public record WsTicketResponse(
        String ticket,
        long expiresInSeconds,
        UUID storeId
    ) {
    }
}
