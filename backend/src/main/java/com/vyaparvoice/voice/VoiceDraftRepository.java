package com.vyaparvoice.voice;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VoiceDraftRepository extends JpaRepository<VoiceDraftEntity, UUID> {

    List<VoiceDraftEntity> findByStoreIdOrderByCreatedAtDesc(UUID storeId);

    List<VoiceDraftEntity> findByStoreIdAndStatusInOrderByCreatedAtDesc(UUID storeId, List<String> statuses);

    Optional<VoiceDraftEntity> findByIdAndStoreId(UUID id, UUID storeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from VoiceDraftEntity d where d.id = :id and d.storeId = :storeId")
    Optional<VoiceDraftEntity> findByIdAndStoreIdForUpdate(@Param("id") UUID id, @Param("storeId") UUID storeId);
}
