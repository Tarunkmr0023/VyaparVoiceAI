package com.vyaparvoice.sales;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SaleRepository extends JpaRepository<SaleEntity, UUID> {

    List<SaleEntity> findByStoreIdOrderByCreatedAtDesc(UUID storeId);

    Optional<SaleEntity> findByIdAndStoreId(UUID id, UUID storeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SaleEntity s WHERE s.id = :id AND s.storeId = :storeId")
    Optional<SaleEntity> findByIdAndStoreIdForUpdate(@Param("id") UUID id, @Param("storeId") UUID storeId);

    Optional<SaleEntity> findByStoreIdAndIdempotencyKey(UUID storeId, String idempotencyKey);

    Optional<SaleEntity> findByStoreIdAndReversalIdempotencyKey(UUID storeId, String reversalIdempotencyKey);

    long countByStoreId(UUID storeId);

    long countByStoreIdAndStatus(UUID storeId, String status);

    @Query("""
        SELECT COUNT(s)
        FROM SaleEntity s
        WHERE s.storeId = :storeId
          AND s.status = :status
          AND (CAST(:fromTime AS timestamp) IS NULL OR s.createdAt >= :fromTime)
          AND (CAST(:toTime AS timestamp) IS NULL OR s.createdAt <= :toTime)
        """)
    long countByStoreAndStatusInRange(
        @Param("storeId") UUID storeId,
        @Param("status") String status,
        @Param("fromTime") Instant fromTime,
        @Param("toTime") Instant toTime
    );

    @Query("""
        SELECT COALESCE(SUM(s.totalAmountInr), 0)
        FROM SaleEntity s
        WHERE s.storeId = :storeId
          AND s.status = :status
          AND (:paymentMode IS NULL OR s.paymentMode = :paymentMode)
          AND (CAST(:fromTime AS timestamp) IS NULL OR s.createdAt >= :fromTime)
          AND (CAST(:toTime AS timestamp) IS NULL OR s.createdAt <= :toTime)
        """)
    BigDecimal sumTotalByStoreAndStatusAndPaymentModeInRange(
        @Param("storeId") UUID storeId,
        @Param("status") String status,
        @Param("paymentMode") String paymentMode,
        @Param("fromTime") Instant fromTime,
        @Param("toTime") Instant toTime
    );

    @Query("""
        SELECT s FROM SaleEntity s
        WHERE s.storeId = :storeId
          AND (:paymentMode IS NULL OR s.paymentMode = :paymentMode)
          AND (:status IS NULL OR s.status = :status)
          AND (CAST(:fromTime AS timestamp) IS NULL OR s.createdAt >= :fromTime)
          AND (CAST(:toTime AS timestamp) IS NULL OR s.createdAt <= :toTime)
        ORDER BY s.createdAt DESC
        """)
    Page<SaleEntity> findFiltered(
        @Param("storeId") UUID storeId,
        @Param("paymentMode") String paymentMode,
        @Param("status") String status,
        @Param("fromTime") Instant fromTime,
        @Param("toTime") Instant toTime,
        Pageable pageable
    );
}
