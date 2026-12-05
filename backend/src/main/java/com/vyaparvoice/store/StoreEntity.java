package com.vyaparvoice.store;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "stores")
public class StoreEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @NotBlank
    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @NotBlank
    @Column(name = "owner_name", nullable = false, length = 120)
    private String ownerName;

    @Column(name = "login_email", length = 160)
    private String loginEmail;

    @JsonIgnore
    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    @NotBlank
    @Column(name = "preferred_language", nullable = false, length = 20)
    private String preferredLanguage = "hinglish";

    @NotNull
    @Column(name = "po_approval_limit_inr", nullable = false, precision = 12, scale = 2)
    private BigDecimal poApprovalLimitInr = new BigDecimal("10000.00");

    @NotNull
    @Column(name = "default_credit_limit_inr", nullable = false, precision = 12, scale = 2)
    private BigDecimal defaultCreditLimitInr = new BigDecimal("3500.00");

    @NotBlank
    @Column(name = "po_confirmation_policy", nullable = false, length = 40)
    private String poConfirmationPolicy = "CONFIRM_WITHIN_LIMIT";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public void setOwnerName(String ownerName) {
        this.ownerName = ownerName;
    }

    public String getLoginEmail() {
        return loginEmail;
    }

    public void setLoginEmail(String loginEmail) {
        this.loginEmail = loginEmail;
    }

    @JsonIgnore
    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getPreferredLanguage() {
        return preferredLanguage;
    }

    public void setPreferredLanguage(String preferredLanguage) {
        this.preferredLanguage = preferredLanguage;
    }

    public BigDecimal getPoApprovalLimitInr() {
        return poApprovalLimitInr;
    }

    public void setPoApprovalLimitInr(BigDecimal poApprovalLimitInr) {
        this.poApprovalLimitInr = poApprovalLimitInr;
    }

    public BigDecimal getDefaultCreditLimitInr() {
        return defaultCreditLimitInr;
    }

    public void setDefaultCreditLimitInr(BigDecimal defaultCreditLimitInr) {
        this.defaultCreditLimitInr = defaultCreditLimitInr;
    }

    public String getPoConfirmationPolicy() {
        return poConfirmationPolicy;
    }

    public void setPoConfirmationPolicy(String poConfirmationPolicy) {
        this.poConfirmationPolicy = poConfirmationPolicy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
