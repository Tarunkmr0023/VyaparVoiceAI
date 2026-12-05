package com.vyaparvoice.purchaseorder;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.approval.ApprovalRequestEntity;
import com.vyaparvoice.approval.ApprovalRequestRepository;
import com.vyaparvoice.common.BusinessConflictException;
import com.vyaparvoice.common.HashUtil;
import com.vyaparvoice.common.ResourceNotFoundException;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductEntity;
import com.vyaparvoice.product.ProductRepository;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.PurchaseOrderItemRequest;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.PurchaseOrderItemResponse;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.PurchaseOrderRequest;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.PurchaseOrderResponse;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class PurchaseOrderService {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PENDING_APPROVAL = "PENDING_APPROVAL";
    public static final String STATUS_CONFIRMED = "CONFIRMED";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderItemRepository itemRepository;
    private final SupplierRepository supplierRepository;
    private final ProductRepository productRepository;
    private final StoreService storeService;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final ActivityService activityService;

    public PurchaseOrderService(
        PurchaseOrderRepository purchaseOrderRepository,
        PurchaseOrderItemRepository itemRepository,
        SupplierRepository supplierRepository,
        ProductRepository productRepository,
        StoreService storeService,
        ApprovalRequestRepository approvalRequestRepository,
        ActivityService activityService
    ) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.itemRepository = itemRepository;
        this.supplierRepository = supplierRepository;
        this.productRepository = productRepository;
        this.storeService = storeService;
        this.approvalRequestRepository = approvalRequestRepository;
        this.activityService = activityService;
    }

    @Transactional
    public PurchaseOrderResponse createDraft(StoreContext ctx, PurchaseOrderRequest request) {
        return createDraft(ctx, request, null);
    }

    @Transactional
    public PurchaseOrderResponse createDraft(StoreContext ctx, PurchaseOrderRequest request, String headerIdempotencyKey) {
        String idempotencyKey = StringUtils.hasText(headerIdempotencyKey) ? headerIdempotencyKey.trim() : null;
        String payloadHash = idempotencyKey != null ? computePoRequestHash(request) : null;

        if (idempotencyKey != null) {
            Optional<PurchaseOrderEntity> existingOpt = purchaseOrderRepository
                .findByStoreIdAndIdempotencyKey(ctx.storeId(), idempotencyKey);
            if (existingOpt.isPresent()) {
                PurchaseOrderEntity existing = existingOpt.get();
                if (!payloadHash.equals(existing.getIdempotencyHash())) {
                    throw new BusinessConflictException(
                        "IDEMPOTENCY_KEY_CONFLICT",
                        "Idempotency key already used for a different purchase order payload"
                    );
                }
                List<PurchaseOrderItemEntity> items = itemRepository
                    .findByStoreIdAndPurchaseOrderId(ctx.storeId(), existing.getId());
                UUID linkedApprovalId = approvalRequestRepository
                    .findFirstByStoreIdAndRequestTypeAndReferenceIdOrderByCreatedAtDesc(
                        ctx.storeId(), "PURCHASE_ORDER", existing.getId()
                    )
                    .map(ApprovalRequestEntity::getId)
                    .orElse(null);
                return toResponse(existing, items, linkedApprovalId, true);
            }
        }

        SupplierEntity supplier = supplierRepository.findByIdAndStoreId(request.supplierId(), ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException(
                "SUPPLIER_NOT_FOUND",
                "Supplier not found in store: " + request.supplierId()
            ));

        PurchaseOrderEntity po = new PurchaseOrderEntity();
        po.setStoreId(ctx.storeId());
        po.setPoNumber(generatePoNumber(ctx.storeId()));
        po.setSupplierId(supplier.getId());
        po.setSupplierName(supplier.getName());
        po.setStatus(STATUS_DRAFT);
        po.setSourceTranscript(StringUtils.hasText(request.sourceTranscript()) ? request.sourceTranscript().trim() : null);
        po.setIdempotencyKey(idempotencyKey);
        po.setIdempotencyHash(payloadHash);

        List<PurchaseOrderItemEntity> items = buildValidatedItems(ctx.storeId(), request.items());
        BigDecimal estimatedTotal = calculateTotal(items);
        po.setEstimatedTotalInr(estimatedTotal);

        PurchaseOrderEntity savedPo = purchaseOrderRepository.save(po);
        for (PurchaseOrderItemEntity item : items) {
            item.setPurchaseOrderId(savedPo.getId());
        }
        List<PurchaseOrderItemEntity> savedItems = itemRepository.saveAll(items);

        activityService.recordSuccess(
            ctx,
            "PO_CREATED",
            "PURCHASE_ORDER",
            savedPo.getId(),
            "Created draft " + savedPo.getPoNumber() + " for " + supplier.getName() + " (Est. ₹" + estimatedTotal + ")"
        );

        return toResponse(savedPo, savedItems, null, false);
    }

    @Transactional
    public PurchaseOrderResponse updateDraft(StoreContext ctx, UUID poId, PurchaseOrderRequest request) {
        PurchaseOrderEntity po = getStorePoLockedOrThrow(ctx.storeId(), poId);
        if (!STATUS_DRAFT.equals(po.getStatus())) {
            throw new BusinessConflictException(
                "PO_NOT_EDITABLE",
                "Purchase order " + po.getPoNumber() + " cannot be modified in status " + po.getStatus()
            );
        }

        SupplierEntity supplier = supplierRepository.findByIdAndStoreId(request.supplierId(), ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException(
                "SUPPLIER_NOT_FOUND",
                "Supplier not found in store: " + request.supplierId()
            ));

        po.setSupplierId(supplier.getId());
        po.setSupplierName(supplier.getName());
        if (request.sourceTranscript() != null) {
            po.setSourceTranscript(StringUtils.hasText(request.sourceTranscript()) ? request.sourceTranscript().trim() : null);
        }

        itemRepository.deleteByStoreIdAndPurchaseOrderId(ctx.storeId(), po.getId());
        itemRepository.flush();

        List<PurchaseOrderItemEntity> newItems = buildValidatedItems(ctx.storeId(), request.items());
        for (PurchaseOrderItemEntity item : newItems) {
            item.setPurchaseOrderId(po.getId());
        }
        BigDecimal estimatedTotal = calculateTotal(newItems);
        po.setEstimatedTotalInr(estimatedTotal);

        PurchaseOrderEntity savedPo = purchaseOrderRepository.save(po);
        List<PurchaseOrderItemEntity> savedItems = itemRepository.saveAll(newItems);

        activityService.recordSuccess(
            ctx,
            "PO_UPDATED",
            "PURCHASE_ORDER",
            savedPo.getId(),
            "Updated draft " + savedPo.getPoNumber() + " (Est. ₹" + estimatedTotal + ")"
        );

        return toResponse(savedPo, savedItems, null, false);
    }

    @Transactional
    public PurchaseOrderResponse submitOrder(StoreContext ctx, UUID poId) {
        PurchaseOrderEntity po = getStorePoLockedOrThrow(ctx.storeId(), poId);
        if (!STATUS_DRAFT.equals(po.getStatus())) {
            throw new BusinessConflictException(
                "INVALID_PO_STATE",
                "Only DRAFT purchase orders can be submitted (current status: " + po.getStatus() + ")"
            );
        }
        if (approvalRequestRepository.existsByStoreIdAndRequestTypeAndReferenceIdAndStatus(
            ctx.storeId(),
            "PURCHASE_ORDER",
            po.getId(),
            "PENDING"
        )) {
            throw new BusinessConflictException(
                "APPROVAL_ALREADY_PENDING",
                "An approval request is already pending for purchase order " + po.getPoNumber()
            );
        }

        List<PurchaseOrderItemEntity> items = itemRepository.findByStoreIdAndPurchaseOrderId(ctx.storeId(), po.getId());
        if (items.isEmpty()) {
            throw new BusinessConflictException("PO_EMPTY", "Purchase order has no items");
        }

        BigDecimal recalculatedTotal = calculateTotal(items);
        po.setEstimatedTotalInr(recalculatedTotal);

        StoreEntity store = storeService.getStoreEntity(ctx.storeId());
        BigDecimal limit = store.getPoApprovalLimitInr();
        boolean exceedsThreshold = recalculatedTotal.compareTo(limit) > 0;
        boolean alwaysRequireApproval = "REQUIRE_APPROVAL".equalsIgnoreCase(store.getPoConfirmationPolicy());

        UUID approvalRequestId = null;
        if (exceedsThreshold || alwaysRequireApproval) {
            po.setStatus(STATUS_PENDING_APPROVAL);
            purchaseOrderRepository.save(po);

            ApprovalRequestEntity approval = new ApprovalRequestEntity();
            approval.setStoreId(ctx.storeId());
            approval.setRequestType("PURCHASE_ORDER");
            approval.setReferenceId(po.getId());
            approval.setTitle(po.getPoNumber() + " • " + po.getSupplierName());
            approval.setSubtitle(items.size() + " items • Order Amount ₹" + recalculatedTotal + " (Limit ₹" + limit + ")");
            approval.setAmountInr(recalculatedTotal);
            approval.setLimitInr(limit);
            approval.setVoiceTranscript(po.getSourceTranscript());
            approval.setStatus("PENDING");
            ApprovalRequestEntity savedApproval = approvalRequestRepository.save(approval);
            approvalRequestId = savedApproval.getId();

            activityService.recordSuccess(
                ctx,
                "APPROVAL_SUBMITTED",
                "PURCHASE_ORDER",
                po.getId(),
                "Submitted " + po.getPoNumber() + " (₹" + recalculatedTotal + ") for owner approval"
            );
        } else {
            // Within configured threshold: confirm via normal confirmation policy without marking as owner-APPROVED
            po.setStatus(STATUS_CONFIRMED);
            purchaseOrderRepository.save(po);

            activityService.recordSuccess(
                ctx,
                "PO_CONFIRMED",
                "PURCHASE_ORDER",
                po.getId(),
                "Confirmed " + po.getPoNumber() + " within threshold ₹" + limit + " (Est. ₹" + recalculatedTotal + ")"
            );
        }

        return toResponse(po, items, approvalRequestId, false);
    }

    @Transactional
    public PurchaseOrderResponse cancelOrder(StoreContext ctx, UUID poId) {
        PurchaseOrderEntity po = getStorePoLockedOrThrow(ctx.storeId(), poId);
        if (!STATUS_DRAFT.equals(po.getStatus()) && !STATUS_PENDING_APPROVAL.equals(po.getStatus())) {
            throw new BusinessConflictException(
                "PO_CANNOT_BE_CANCELLED",
                "Purchase order " + po.getPoNumber() + " cannot be cancelled in status " + po.getStatus()
            );
        }

        po.setStatus(STATUS_CANCELLED);
        PurchaseOrderEntity savedPo = purchaseOrderRepository.save(po);

        approvalRequestRepository
            .findByStoreIdAndRequestTypeAndReferenceIdAndStatus(ctx.storeId(), "PURCHASE_ORDER", po.getId(), "PENDING")
            .ifPresent(req -> {
                req.setStatus("CANCELLED");
                req.setDecidedBy(ctx.actorName());
                req.setDecisionReason("Purchase order cancelled");
                approvalRequestRepository.save(req);
            });

        activityService.recordSuccess(
            ctx,
            "PO_CANCELLED",
            "PURCHASE_ORDER",
            savedPo.getId(),
            "Cancelled purchase order " + savedPo.getPoNumber()
        );

        List<PurchaseOrderItemEntity> items = itemRepository.findByStoreIdAndPurchaseOrderId(ctx.storeId(), savedPo.getId());
        return toResponse(savedPo, items, null, false);
    }

    @Transactional(readOnly = true)
    public PurchaseOrderResponse getOrder(StoreContext ctx, UUID poId) {
        PurchaseOrderEntity po = getStorePoOrThrow(ctx.storeId(), poId);
        List<PurchaseOrderItemEntity> items = itemRepository.findByStoreIdAndPurchaseOrderId(ctx.storeId(), po.getId());
        UUID linkedApprovalId = approvalRequestRepository
            .findFirstByStoreIdAndRequestTypeAndReferenceIdOrderByCreatedAtDesc(ctx.storeId(), "PURCHASE_ORDER", po.getId())
            .map(ApprovalRequestEntity::getId)
            .orElse(null);
        return toResponse(po, items, linkedApprovalId, false);
    }

    @Transactional(readOnly = true)
    public Page<PurchaseOrderResponse> listOrders(StoreContext ctx, String status, Pageable pageable) {
        Page<PurchaseOrderEntity> page = StringUtils.hasText(status)
            ? purchaseOrderRepository.findByStoreIdAndStatusOrderByCreatedAtDesc(
                ctx.storeId(),
                status.trim().toUpperCase(),
                pageable
            )
            : purchaseOrderRepository.findByStoreIdOrderByCreatedAtDesc(ctx.storeId(), pageable);

        return page.map(po -> {
            List<PurchaseOrderItemEntity> items = itemRepository
                .findByStoreIdAndPurchaseOrderId(ctx.storeId(), po.getId());
            UUID linkedApprovalId = approvalRequestRepository
                .findFirstByStoreIdAndRequestTypeAndReferenceIdOrderByCreatedAtDesc(ctx.storeId(), "PURCHASE_ORDER", po.getId())
                .map(ApprovalRequestEntity::getId)
                .orElse(null);
            return toResponse(po, items, linkedApprovalId, false);
        });
    }

    private List<PurchaseOrderItemEntity> buildValidatedItems(UUID storeId, List<PurchaseOrderItemRequest> requests) {
        List<PurchaseOrderItemEntity> items = new ArrayList<>();
        for (PurchaseOrderItemRequest req : requests) {
            ProductEntity product = productRepository.findByIdAndStoreId(req.productId(), storeId)
                .orElseThrow(() -> new ResourceNotFoundException(
                    "PRODUCT_NOT_FOUND",
                    "Product not found in store: " + req.productId()
                ));
            BigDecimal unitCost = req.estimatedUnitCostInr() != null
                ? req.estimatedUnitCostInr()
                : product.getUnitPriceInr();
            PurchaseOrderItemEntity item = new PurchaseOrderItemEntity();
            item.setStoreId(storeId);
            item.setProductId(product.getId());
            item.setProductNameSnapshot(product.getName());
            item.setQuantity(req.quantity());
            item.setEstimatedUnitCostInr(unitCost);
            items.add(item);
        }
        return items;
    }

    private BigDecimal calculateTotal(List<PurchaseOrderItemEntity> items) {
        return items.stream()
            .map(i -> i.getEstimatedUnitCostInr().multiply(BigDecimal.valueOf(i.getQuantity())))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private PurchaseOrderEntity getStorePoOrThrow(UUID storeId, UUID poId) {
        return purchaseOrderRepository.findByIdAndStoreId(poId, storeId)
            .orElseThrow(() -> new ResourceNotFoundException("PO_NOT_FOUND", "Purchase order not found: " + poId));
    }

    private PurchaseOrderEntity getStorePoLockedOrThrow(UUID storeId, UUID poId) {
        return purchaseOrderRepository.findByIdAndStoreIdForUpdate(poId, storeId)
            .orElseThrow(() -> new ResourceNotFoundException("PO_NOT_FOUND", "Purchase order not found: " + poId));
    }

    private String generatePoNumber(UUID storeId) {
        long nextSeq = 201L + purchaseOrderRepository.countByStoreId(storeId);
        return "PO-" + nextSeq + "-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
    }

    private String computePoRequestHash(PurchaseOrderRequest request) {
        String itemsKey = request.items().stream()
            .map(i -> i.productId() + ":" + i.quantity() + ":"
                + (i.estimatedUnitCostInr() != null ? i.estimatedUnitCostInr().stripTrailingZeros().toPlainString() : "DEFAULT"))
            .sorted()
            .collect(Collectors.joining(","));
        return HashUtil.sha256(request.supplierId() + "|" + itemsKey);
    }

    private PurchaseOrderResponse toResponse(
        PurchaseOrderEntity po,
        List<PurchaseOrderItemEntity> items,
        UUID approvalRequestId,
        boolean duplicateReplay
    ) {
        List<PurchaseOrderItemResponse> itemResponses = items.stream()
            .map(PurchaseOrderItemResponse::from)
            .toList();
        return new PurchaseOrderResponse(
            po.getId(),
            po.getStoreId(),
            po.getPoNumber(),
            po.getSupplierId(),
            po.getSupplierName(),
            po.getStatus(),
            po.getEstimatedTotalInr(),
            approvalRequestId,
            po.getApprovedBy(),
            po.getApprovedAt(),
            po.getRejectionReason(),
            po.getSourceTranscript(),
            itemResponses,
            po.getCreatedAt(),
            po.getUpdatedAt(),
            duplicateReplay
        );
    }
}
