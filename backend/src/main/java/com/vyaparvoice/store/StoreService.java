package com.vyaparvoice.store;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.common.BusinessValidationException;
import com.vyaparvoice.common.ForbiddenAccessException;
import com.vyaparvoice.common.ResourceNotFoundException;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.store.StoreDtos.StoreResponse;
import com.vyaparvoice.store.StoreDtos.UpdateStoreRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class StoreService {

    private static final Set<String> SUPPORTED_LANGUAGES = Set.of("hi", "hinglish", "en");
    private static final Set<String> SUPPORTED_PO_POLICIES = Set.of("CONFIRM_WITHIN_LIMIT", "REQUIRE_APPROVAL");

    private final StoreRepository storeRepository;
    private final ActivityService activityService;

    public StoreService(StoreRepository storeRepository, ActivityService activityService) {
        this.storeRepository = storeRepository;
        this.activityService = activityService;
    }

    @Transactional(readOnly = true)
    public StoreResponse getCurrentStore(StoreContext ctx) {
        return StoreResponse.from(getStoreEntity(ctx.storeId()));
    }

    @Transactional
    public StoreResponse updateCurrentStore(StoreContext ctx, UpdateStoreRequest request) {
        if (!ctx.isOwner()) {
            throw new ForbiddenAccessException(
                "UNAUTHORIZED_STORE_UPDATE",
                "Only the authenticated store owner can update store settings"
            );
        }
        String language = request.preferredLanguage().trim().toLowerCase();
        if (!SUPPORTED_LANGUAGES.contains(language)) {
            throw new BusinessValidationException(
                "INVALID_LANGUAGE",
                "preferredLanguage must be one of: hi, hinglish, en"
            );
        }

        String poPolicy = StringUtils.hasText(request.poConfirmationPolicy())
            ? request.poConfirmationPolicy().trim().toUpperCase()
            : "CONFIRM_WITHIN_LIMIT";
        if (!SUPPORTED_PO_POLICIES.contains(poPolicy)) {
            throw new BusinessValidationException(
                "INVALID_PO_POLICY",
                "poConfirmationPolicy must be CONFIRM_WITHIN_LIMIT or REQUIRE_APPROVAL"
            );
        }

        StoreEntity store = getStoreEntity(ctx.storeId());
        store.setName(request.name().trim());
        store.setOwnerName(request.ownerName().trim());
        store.setPreferredLanguage(language);
        store.setPoApprovalLimitInr(request.poApprovalLimitInr());
        store.setDefaultCreditLimitInr(request.defaultCreditLimitInr());
        store.setPoConfirmationPolicy(poPolicy);

        StoreEntity saved = storeRepository.save(store);
        activityService.recordSuccess(
            ctx,
            "STORE_UPDATED",
            "STORE",
            saved.getId(),
            "Updated store configuration for " + saved.getName()
        );
        return StoreResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public StoreEntity getStoreEntity(UUID storeId) {
        return storeRepository.findById(storeId)
            .orElseThrow(() -> new ResourceNotFoundException("STORE_NOT_FOUND", "Store not found: " + storeId));
    }
}
