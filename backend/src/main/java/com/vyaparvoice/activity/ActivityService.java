package com.vyaparvoice.activity;

import com.vyaparvoice.activity.ActivityDtos.ActivityLogResponse;
import com.vyaparvoice.common.CorrelationIdFilter;
import com.vyaparvoice.common.StoreContext;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class ActivityService {

    private final ActivityLogRepository activityLogRepository;

    public ActivityService(ActivityLogRepository activityLogRepository) {
        this.activityLogRepository = activityLogRepository;
    }

    @Transactional
    public void recordSuccess(
        StoreContext ctx,
        String actionType,
        String entityType,
        UUID entityId,
        String summary
    ) {
        persist(ctx, actionType, entityType, entityId, "SUCCESS", summary);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(
        StoreContext ctx,
        String actionType,
        String entityType,
        UUID entityId,
        String summary
    ) {
        persist(ctx, actionType, entityType, entityId, "FAILURE", summary);
    }

    @Transactional(readOnly = true)
    public Page<ActivityLogResponse> listActivity(
        StoreContext ctx,
        String actionType,
        String entityType,
        Pageable pageable
    ) {
        String normalizedAction = StringUtils.hasText(actionType) ? actionType.trim().toUpperCase() : null;
        String normalizedEntity = StringUtils.hasText(entityType) ? entityType.trim().toUpperCase() : null;
        return activityLogRepository
            .findFiltered(ctx.storeId(), normalizedAction, normalizedEntity, pageable)
            .map(ActivityLogResponse::from);
    }

    private void persist(
        StoreContext ctx,
        String actionType,
        String entityType,
        UUID entityId,
        String status,
        String summary
    ) {
        ActivityLogEntity entry = new ActivityLogEntity();
        entry.setStoreId(ctx.storeId());
        entry.setActionType(actionType);
        entry.setEntityType(entityType);
        entry.setEntityId(entityId);
        entry.setActor(ctx.actorName());
        entry.setSource(ctx.source());
        entry.setCorrelationId(MDC.get(CorrelationIdFilter.CORRELATION_MDC_KEY));
        entry.setStatus(status);
        entry.setSummary(truncateSummary(summary));
        activityLogRepository.save(entry);
    }

    private String truncateSummary(String summary) {
        if (summary == null) {
            return "";
        }
        return summary.length() <= 500 ? summary : summary.substring(0, 497) + "...";
    }
}
