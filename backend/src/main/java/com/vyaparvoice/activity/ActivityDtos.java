package com.vyaparvoice.activity;

import java.time.Instant;
import java.util.UUID;

public final class ActivityDtos {

    private ActivityDtos() {
    }

    public record ActivityLogResponse(
        UUID id,
        UUID storeId,
        String actionType,
        String entityType,
        UUID entityId,
        String actor,
        String source,
        String correlationId,
        String status,
        String summary,
        Instant createdAt
    ) {
        public static ActivityLogResponse from(ActivityLogEntity entity) {
            return new ActivityLogResponse(
                entity.getId(),
                entity.getStoreId(),
                entity.getActionType(),
                entity.getEntityType(),
                entity.getEntityId(),
                entity.getActor(),
                entity.getSource(),
                entity.getCorrelationId(),
                entity.getStatus(),
                entity.getSummary(),
                entity.getCreatedAt()
            );
        }
    }
}
