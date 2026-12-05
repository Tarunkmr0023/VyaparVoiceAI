package com.vyaparvoice.activity;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ActivityLogRepository extends JpaRepository<ActivityLogEntity, UUID> {

    @Query("""
        SELECT a FROM ActivityLogEntity a
        WHERE a.storeId = :storeId
          AND (:actionType IS NULL OR a.actionType = :actionType)
          AND (:entityType IS NULL OR a.entityType = :entityType)
        ORDER BY a.createdAt DESC
        """)
    Page<ActivityLogEntity> findFiltered(
        @Param("storeId") UUID storeId,
        @Param("actionType") String actionType,
        @Param("entityType") String entityType,
        Pageable pageable
    );
}
