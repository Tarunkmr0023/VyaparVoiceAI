package com.vyaparvoice.purchaseorder;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrderEntity, UUID> {

    List<PurchaseOrderEntity> findByStoreIdOrderByCreatedAtDesc(UUID storeId);

    Page<PurchaseOrderEntity> findByStoreIdOrderByCreatedAtDesc(UUID storeId, Pageable pageable);

    Page<PurchaseOrderEntity> findByStoreIdAndStatusOrderByCreatedAtDesc(
        UUID storeId,
        String status,
        Pageable pageable
    );

    Optional<PurchaseOrderEntity> findByIdAndStoreId(UUID id, UUID storeId);

    Optional<PurchaseOrderEntity> findByStoreIdAndIdempotencyKey(UUID storeId, String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT po FROM PurchaseOrderEntity po WHERE po.id = :id AND po.storeId = :storeId")
    Optional<PurchaseOrderEntity> findByIdAndStoreIdForUpdate(@Param("id") UUID id, @Param("storeId") UUID storeId);

    long countByStoreId(UUID storeId);
}
