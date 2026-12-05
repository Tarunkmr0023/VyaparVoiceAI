package com.vyaparvoice.approval;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.approval.ApprovalDtos.ApprovalResponse;
import com.vyaparvoice.common.BusinessConflictException;
import com.vyaparvoice.common.ForbiddenAccessException;
import com.vyaparvoice.common.ResourceNotFoundException;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductEntity;
import com.vyaparvoice.product.ProductRepository;
import com.vyaparvoice.purchaseorder.PurchaseOrderEntity;
import com.vyaparvoice.purchaseorder.PurchaseOrderRepository;
import com.vyaparvoice.purchaseorder.PurchaseOrderService;
import com.vyaparvoice.sales.SaleEntity;
import com.vyaparvoice.sales.SaleItemEntity;
import com.vyaparvoice.sales.SaleItemRepository;
import com.vyaparvoice.sales.SaleRepository;
import com.vyaparvoice.udhaar.UdhaarService;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class ApprovalService {

    public static final String TYPE_PURCHASE_ORDER = "PURCHASE_ORDER";
    public static final String TYPE_CREDIT_LIMIT_OVERRIDE = "CREDIT_LIMIT_OVERRIDE";
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";

    private final ApprovalRequestRepository approvalRequestRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final SaleRepository saleRepository;
    private final SaleItemRepository saleItemRepository;
    private final ProductRepository productRepository;
    private final UdhaarService udhaarService;
    private final ActivityService activityService;

    public ApprovalService(
        ApprovalRequestRepository approvalRequestRepository,
        PurchaseOrderRepository purchaseOrderRepository,
        SaleRepository saleRepository,
        SaleItemRepository saleItemRepository,
        ProductRepository productRepository,
        UdhaarService udhaarService,
        ActivityService activityService
    ) {
        this.approvalRequestRepository = approvalRequestRepository;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.saleRepository = saleRepository;
        this.saleItemRepository = saleItemRepository;
        this.productRepository = productRepository;
        this.udhaarService = udhaarService;
        this.activityService = activityService;
    }

    @Transactional(readOnly = true)
    public List<ApprovalResponse> listApprovals(StoreContext ctx, String status) {
        List<ApprovalRequestEntity> entities = StringUtils.hasText(status)
            ? approvalRequestRepository.findByStoreIdAndStatusOrderByCreatedAtDesc(
                ctx.storeId(),
                status.trim().toUpperCase()
            )
            : approvalRequestRepository.findByStoreIdOrderByCreatedAtDesc(ctx.storeId());
        return entities.stream().map(ApprovalResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public ApprovalResponse getApproval(StoreContext ctx, UUID approvalId) {
        ApprovalRequestEntity entity = approvalRequestRepository.findByIdAndStoreId(approvalId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("APPROVAL_NOT_FOUND", "Approval not found: " + approvalId));
        return ApprovalResponse.from(entity);
    }

    @Transactional
    public ApprovalResponse approve(StoreContext ctx, UUID approvalId, String reason) {
        requireOwnerRole(ctx);

        ApprovalRequestEntity approval = approvalRequestRepository
            .findByIdAndStoreIdForUpdate(approvalId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("APPROVAL_NOT_FOUND", "Approval not found: " + approvalId));

        if (!STATUS_PENDING.equals(approval.getStatus())) {
            String decidedBy = StringUtils.hasText(approval.getDecidedBy()) ? approval.getDecidedBy() : "owner";
            if (STATUS_APPROVED.equals(approval.getStatus())) {
                throw new BusinessConflictException(
                    "APPROVAL_ALREADY_DECIDED",
                    "Approval request has already been decided with status APPROVED by " + decidedBy
                );
            }
            if (STATUS_REJECTED.equals(approval.getStatus())) {
                throw new BusinessConflictException(
                    "APPROVAL_ALREADY_DECIDED",
                    "Conflict: approval request has already been decided with status REJECTED by " + decidedBy
                );
            }
            throw new BusinessConflictException(
                "APPROVAL_ALREADY_DECIDED",
                "Approval request has already been decided with status " + approval.getStatus()
            );
        }

        Instant now = Instant.now();
        approval.setStatus(STATUS_APPROVED);
        approval.setDecidedBy(ctx.actorName());
        approval.setDecidedAt(now);
        approval.setDecisionReason(StringUtils.hasText(reason) ? reason.trim() : "Approved by owner");

        if (TYPE_PURCHASE_ORDER.equals(approval.getRequestType())) {
            applyPurchaseOrderApproval(ctx, approval, now);
        } else if (TYPE_CREDIT_LIMIT_OVERRIDE.equals(approval.getRequestType())) {
            applyCreditOverrideApproval(ctx, approval);
        } else {
            throw new BusinessConflictException(
                "UNSUPPORTED_APPROVAL_TYPE",
                "Unsupported approval type: " + approval.getRequestType()
            );
        }

        ApprovalRequestEntity saved = approvalRequestRepository.save(approval);
        activityService.recordSuccess(
            ctx,
            "APPROVAL_APPROVED",
            "APPROVAL_REQUEST",
            saved.getId(),
            "Approved " + saved.getRequestType() + " request for " + saved.getTitle() + " (₹" + saved.getAmountInr() + ")"
        );
        return ApprovalResponse.from(saved);
    }

    @Transactional
    public ApprovalResponse reject(StoreContext ctx, UUID approvalId, String reason) {
        requireOwnerRole(ctx);

        ApprovalRequestEntity approval = approvalRequestRepository
            .findByIdAndStoreIdForUpdate(approvalId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("APPROVAL_NOT_FOUND", "Approval not found: " + approvalId));

        if (!STATUS_PENDING.equals(approval.getStatus())) {
            String decidedBy = StringUtils.hasText(approval.getDecidedBy()) ? approval.getDecidedBy() : "owner";
            if (STATUS_REJECTED.equals(approval.getStatus())) {
                throw new BusinessConflictException(
                    "APPROVAL_ALREADY_DECIDED",
                    "Approval request has already been decided with status REJECTED by " + decidedBy
                );
            }
            if (STATUS_APPROVED.equals(approval.getStatus())) {
                throw new BusinessConflictException(
                    "APPROVAL_ALREADY_DECIDED",
                    "Conflict: approval request has already been decided with status APPROVED by " + decidedBy
                );
            }
            throw new BusinessConflictException(
                "APPROVAL_ALREADY_DECIDED",
                "Approval request has already been decided with status " + approval.getStatus()
            );
        }

        String trimmedReason = reason.trim();
        Instant now = Instant.now();
        approval.setStatus(STATUS_REJECTED);
        approval.setDecidedBy(ctx.actorName());
        approval.setDecidedAt(now);
        approval.setDecisionReason(trimmedReason);

        if (TYPE_PURCHASE_ORDER.equals(approval.getRequestType())) {
            PurchaseOrderEntity po = purchaseOrderRepository
                .findByIdAndStoreIdForUpdate(approval.getReferenceId(), ctx.storeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                    "PO_NOT_FOUND",
                    "Linked purchase order not found: " + approval.getReferenceId()
                ));
            if (!PurchaseOrderService.STATUS_PENDING_APPROVAL.equals(po.getStatus())) {
                throw new BusinessConflictException(
                    "INVALID_PO_STATE",
                    "Purchase order is not pending approval: " + po.getStatus()
                );
            }
            po.setStatus(PurchaseOrderService.STATUS_REJECTED);
            po.setRejectionReason(trimmedReason);
            purchaseOrderRepository.save(po);
        } else if (TYPE_CREDIT_LIMIT_OVERRIDE.equals(approval.getRequestType())) {
            saleRepository.findByIdAndStoreIdForUpdate(approval.getReferenceId(), ctx.storeId())
                .ifPresent(sale -> {
                    if (!"PENDING_APPROVAL".equals(sale.getStatus())) {
                        throw new BusinessConflictException(
                            "INVALID_SALE_STATE",
                            "Linked sale is not pending approval: " + sale.getStatus()
                        );
                    }
                    sale.setStatus("REJECTED");
                    saleRepository.save(sale);
                });
        }

        ApprovalRequestEntity saved = approvalRequestRepository.save(approval);
        activityService.recordSuccess(
            ctx,
            "APPROVAL_REJECTED",
            "APPROVAL_REQUEST",
            saved.getId(),
            "Rejected " + saved.getRequestType() + " request for " + saved.getTitle() + ": " + trimmedReason
        );
        return ApprovalResponse.from(saved);
    }

    private void applyPurchaseOrderApproval(StoreContext ctx, ApprovalRequestEntity approval, Instant now) {
        PurchaseOrderEntity po = purchaseOrderRepository
            .findByIdAndStoreIdForUpdate(approval.getReferenceId(), ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException(
                "PO_NOT_FOUND",
                "Linked purchase order not found: " + approval.getReferenceId()
            ));
        if (!PurchaseOrderService.STATUS_PENDING_APPROVAL.equals(po.getStatus())) {
            throw new BusinessConflictException(
                "INVALID_PO_STATE",
                "Purchase order cannot be approved in status " + po.getStatus()
            );
        }
        po.setStatus(PurchaseOrderService.STATUS_APPROVED);
        po.setApprovedBy(ctx.actorName());
        po.setApprovedAt(now);
        purchaseOrderRepository.save(po);
    }

    private void applyCreditOverrideApproval(StoreContext ctx, ApprovalRequestEntity approval) {
        Optional<SaleEntity> linkedSaleOpt = saleRepository
            .findByIdAndStoreIdForUpdate(approval.getReferenceId(), ctx.storeId());

        if (linkedSaleOpt.isPresent()) {
            SaleEntity sale = linkedSaleOpt.get();
            if (!"PENDING_APPROVAL".equals(sale.getStatus())) {
                throw new BusinessConflictException(
                    "INVALID_SALE_STATE",
                    "Linked sale is not pending approval: " + sale.getStatus()
                );
            }

            List<SaleItemEntity> items = saleItemRepository.findByStoreIdAndSaleId(ctx.storeId(), sale.getId());
            List<UUID> productIds = items.stream()
                .map(SaleItemEntity::getProductId)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
            List<ProductEntity> lockedProducts = productRepository
                .findAllByStoreIdAndIdInForUpdate(ctx.storeId(), productIds);
            Map<UUID, ProductEntity> productMap = lockedProducts.stream()
                .collect(Collectors.toMap(ProductEntity::getId, p -> p));

            for (SaleItemEntity item : items) {
                ProductEntity product = productMap.get(item.getProductId());
                if (product == null || product.getStockQty() < item.getQuantity()) {
                    throw new BusinessConflictException(
                        "INSUFFICIENT_STOCK",
                        "Insufficient stock to complete approved sale " + sale.getBillNumber()
                    );
                }
                product.setStockQty(product.getStockQty() - item.getQuantity());
            }
            productRepository.saveAll(lockedProducts);

            sale.setStatus("COMPLETED");
            saleRepository.save(sale);

            udhaarService.applySaleCredit(
                ctx,
                sale.getCustomerId(),
                sale.getTotalAmountInr(),
                sale.getId(),
                "Approved credit override for " + sale.getBillNumber()
            );
        } else {
            // Direct customer credit override request (referenceId = customerId)
            udhaarService.applySaleCredit(
                ctx,
                approval.getReferenceId(),
                approval.getAmountInr(),
                null,
                "Approved credit-limit override"
            );
        }
    }

    private void requireOwnerRole(StoreContext ctx) {
        if (!ctx.isOwner()) {
            throw new ForbiddenAccessException(
                "UNAUTHORIZED_APPROVER",
                "Only store owners are authorized to approve or reject requests"
            );
        }
    }
}
