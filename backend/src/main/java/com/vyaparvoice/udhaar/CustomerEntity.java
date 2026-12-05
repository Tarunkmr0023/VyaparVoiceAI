package com.vyaparvoice.udhaar;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "customers")
public class CustomerEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @NotNull
    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @NotBlank
    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "shop_name", length = 160)
    private String shopName;

    @Column(name = "phone", length = 20)
    private String phone;

    @NotNull
    @Column(name = "credit_limit_inr", nullable = false, precision = 12, scale = 2)
    private BigDecimal creditLimitInr = new BigDecimal("3500.00");

    @NotNull
    @Column(name = "current_balance_inr", nullable = false, precision = 12, scale = 2)
    private BigDecimal currentBalanceInr = BigDecimal.ZERO;

    @Column(name = "last_paid_at")
    private Instant lastPaidAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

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

    public UUID getStoreId() {
        return storeId;
    }

    public void setStoreId(UUID storeId) {
        this.storeId = storeId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getShopName() {
        return shopName;
    }

    public void setShopName(String shopName) {
        this.shopName = shopName;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public BigDecimal getCreditLimitInr() {
        return creditLimitInr;
    }

    public void setCreditLimitInr(BigDecimal creditLimitInr) {
        this.creditLimitInr = creditLimitInr;
    }

    public BigDecimal getCurrentBalanceInr() {
        return currentBalanceInr;
    }

    public void setCurrentBalanceInr(BigDecimal currentBalanceInr) {
        this.currentBalanceInr = currentBalanceInr;
    }

    public Instant getLastPaidAt() {
        return lastPaidAt;
    }

    public void setLastPaidAt(Instant lastPaidAt) {
        this.lastPaidAt = lastPaidAt;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
