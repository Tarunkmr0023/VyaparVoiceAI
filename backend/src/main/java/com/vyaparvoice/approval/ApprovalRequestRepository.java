package com.vyaparvoice.approval;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequestEntity, UUID> {

    List<ApprovalRequestEntity> findByStoreIdAndStatusOrderByCreatedAtDesc(UUID storeId, String status);

    List<ApprovalRequestEntity> findByStoreIdOrderByCreatedAtDesc(UUID storeId);

    Optional<ApprovalRequestEntity> findByIdAndStoreId(UUID id, UUID storeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM ApprovalRequestEntity a WHERE a.id = :id AND a.storeId = :storeId")
    Optional<ApprovalRequestEntity> findByIdAndStoreIdForUpdate(@Param("id") UUID id, @Param("storeId") UUID storeId);

    boolean existsByStoreIdAndRequestTypeAndReferenceIdAndStatus(
        UUID storeId,
        String requestType,
        UUID referenceId,
        String status
    );

    Optional<ApprovalRequestEntity> findByStoreIdAndRequestTypeAndReferenceIdAndStatus(
        UUID storeId,
        String requestType,
        UUID referenceId,
        String status
    );

    Optional<ApprovalRequestEntity> findFirstByStoreIdAndRequestTypeAndReferenceIdOrderByCreatedAtDesc(
        UUID storeId,
        String requestType,
        UUID referenceId
    );
}
