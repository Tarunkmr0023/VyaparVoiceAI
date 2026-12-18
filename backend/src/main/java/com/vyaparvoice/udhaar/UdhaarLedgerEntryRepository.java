package com.vyaparvoice.udhaar;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UdhaarLedgerEntryRepository extends JpaRepository<UdhaarLedgerEntryEntity, UUID> {

    List<UdhaarLedgerEntryEntity> findByStoreIdAndCustomerIdOrderByCreatedAtDesc(UUID storeId, UUID customerId);

    Page<UdhaarLedgerEntryEntity> findByStoreIdAndCustomerIdOrderByCreatedAtDesc(
        UUID storeId,
        UUID customerId,
        Pageable pageable
    );

    List<UdhaarLedgerEntryEntity> findByStoreIdAndEntryTypeOrderByCreatedAtDesc(
        UUID storeId,
        String entryType,
        Pageable pageable
    );

    Optional<UdhaarLedgerEntryEntity> findByStoreIdAndIdempotencyKey(UUID storeId, String idempotencyKey);

    @Query("""
        SELECT COALESCE(SUM(
            CASE
                WHEN e.entryType = 'CREDIT' THEN e.amountInr
                WHEN e.entryType IN ('PAYMENT', 'CREDIT_REVERSAL') THEN -e.amountInr
                ELSE 0
            END
        ), 0)
        FROM UdhaarLedgerEntryEntity e
        WHERE e.storeId = :storeId AND e.customerId = :customerId
        """)
    BigDecimal calculateLedgerBalance(@Param("storeId") UUID storeId, @Param("customerId") UUID customerId);

    @Query("""
        SELECT COALESCE(SUM(e.amountInr), 0)
        FROM UdhaarLedgerEntryEntity e
        WHERE e.storeId = :storeId AND e.entryType = 'PAYMENT'
        """)
    BigDecimal sumTotalPaymentsByStore(@Param("storeId") UUID storeId);

    @Query("""
        SELECT COALESCE(SUM(e.amountInr), 0)
        FROM UdhaarLedgerEntryEntity e
        WHERE e.storeId = :storeId
          AND e.entryType = 'PAYMENT'
          AND (CAST(:fromTime AS timestamp) IS NULL OR e.createdAt >= :fromTime)
          AND (CAST(:toTime AS timestamp) IS NULL OR e.createdAt <= :toTime)
        """)
    BigDecimal sumTotalPaymentsByStoreInRange(
        @Param("storeId") UUID storeId,
        @Param("fromTime") Instant fromTime,
        @Param("toTime") Instant toTime
    );
}
