package com.vyaparvoice.activity;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiActionLogRepository extends JpaRepository<AiActionLogEntity, UUID> {

    List<AiActionLogEntity> findByStoreIdOrderByCreatedAtDesc(UUID storeId);

    Page<AiActionLogEntity> findByStoreIdOrderByCreatedAtDesc(UUID storeId, Pageable pageable);
}
