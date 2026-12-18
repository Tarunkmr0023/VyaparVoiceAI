package com.vyaparvoice.sales;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.approval.ApprovalRequestEntity;
import com.vyaparvoice.approval.ApprovalRequestRepository;
import com.vyaparvoice.common.BusinessConflictException;
import com.vyaparvoice.common.BusinessValidationException;
import com.vyaparvoice.common.ForbiddenAccessException;
import com.vyaparvoice.common.HashUtil;
import com.vyaparvoice.common.ResourceNotFoundException;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductEntity;
import com.vyaparvoice.product.ProductRepository;
import com.vyaparvoice.sales.SaleDtos.CancelSaleRequest;
import com.vyaparvoice.sales.SaleDtos.CancelSaleResponse;
import com.vyaparvoice.sales.SaleDtos.CreateSaleRequest;
import com.vyaparvoice.sales.SaleDtos.SaleItemRequest;
import com.vyaparvoice.sales.SaleDtos.SaleItemResponse;
import com.vyaparvoice.sales.SaleDtos.SaleResponse;
import com.vyaparvoice.udhaar.CustomerEntity;
import com.vyaparvoice.udhaar.CustomerRepository;
import com.vyaparvoice.udhaar.UdhaarService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class SaleService {

    private static final Set<String> VALID_PAYMENT_MODES = Set.of("CASH", "UPI", "UDHAAR");
    private static final Set<String> VALID_CHANNELS = Set.of("VOICE", "QUICK_BILL", "POS");

    private final SaleRepository saleRepository;
    private final SaleItemRepository saleItemRepository;
    private final ProductRepository productRepository;
    private final CustomerRepository customerRepository;
    private final UdhaarService udhaarService;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final ActivityService activityService;

    public SaleService(
        SaleRepository saleRepository,
        SaleItemRepository saleItemRepository,
        ProductRepository productRepository,
        CustomerRepository customerRepository,
        UdhaarService udhaarService,
        ApprovalRequestRepository approvalRequestRepository,
        ActivityService activityService
    ) {
        this.saleRepository = saleRepository;
        this.saleItemRepository = saleItemRepository;
        this.productRepository = productRepository;
        this.customerRepository = customerRepository;
        this.udhaarService = udhaarService;
        this.approvalRequestRepository = approvalRequestRepository;
        this.activityService = activityService;
    }

    @Transactional
    public SaleResponse createSale(StoreContext ctx, CreateSaleRequest request, String headerIdempotencyKey) {
        String paymentMode = request.paymentMode().trim().toUpperCase();
        if (!VALID_PAYMENT_MODES.contains(paymentMode)) {
            throw new BusinessValidationException(
                "INVALID_PAYMENT_MODE",
                "Payment mode must be one of CASH, UPI, UDHAAR"
            );
        }

        String channel = StringUtils.hasText(request.channel())
            ? request.channel().trim().toUpperCase()
            : "QUICK_BILL";
        if (!VALID_CHANNELS.contains(channel)) {
            throw new BusinessValidationException("INVALID_CHANNEL", "Channel must be VOICE, QUICK_BILL, or POS");
        }

        String idempotencyKey = resolveIdempotencyKey(headerIdempotencyKey, request.idempotencyKey());
        String payloadHash = computeRequestHash(request, paymentMode, channel);

        if (idempotencyKey != null) {
            Optional<SaleEntity> existingOpt = saleRepository
                .findByStoreIdAndIdempotencyKey(ctx.storeId(), idempotencyKey);
            if (existingOpt.isPresent()) {
                SaleEntity existing = existingOpt.get();
                if (!payloadHash.equals(existing.getIdempotencyHash())) {
                    throw new BusinessConflictException(
                        "IDEMPOTENCY_KEY_CONFLICT",
                        "Idempotency key already used for a different sale payload"
                    );
                }
                List<SaleItemResponse> items = saleItemRepository
                    .findByStoreIdAndSaleId(ctx.storeId(), existing.getId())
                    .stream()
                    .map(SaleItemResponse::from)
                    .toList();
                return toResponse(existing, items, null, true);
            }
        }

        // Resolve product IDs within the store first (without trusting client prices/totals)
        Map<UUID, Integer> requestedQuantities = new LinkedHashMap<>();
        for (SaleItemRequest item : request.items()) {
            UUID resolvedProductId = resolveStoreProductId(ctx.storeId(), item);
            requestedQuantities.merge(resolvedProductId, item.quantity(), Integer::sum);
        }

        // Lock products deterministically ordered by UUID to prevent concurrent overselling & deadlocks
        List<UUID> sortedIds = requestedQuantities.keySet().stream()
            .sorted(Comparator.naturalOrder())
            .toList();
        List<ProductEntity> lockedProducts = productRepository.findAllByStoreIdAndIdInForUpdate(ctx.storeId(), sortedIds);
        if (lockedProducts.size() != sortedIds.size()) {
            throw new ResourceNotFoundException("PRODUCT_NOT_FOUND", "One or more products were not found in this store");
        }

        Map<UUID, ProductEntity> productById = lockedProducts.stream()
            .collect(Collectors.toMap(ProductEntity::getId, p -> p));

        BigDecimal totalAmount = BigDecimal.ZERO;
        List<SaleItemEntity> pendingItems = new ArrayList<>();

        for (Map.Entry<UUID, Integer> entry : requestedQuantities.entrySet()) {
            ProductEntity product = productById.get(entry.getKey());
            int qty = entry.getValue();
            if (product.getStockQty() < qty) {
                throw new BusinessConflictException(
                    "INSUFFICIENT_STOCK",
                    "Insufficient stock for " + product.getName() + " (" + product.getSku()
                        + "): requested " + qty + ", available " + product.getStockQty()
                );
            }
            BigDecimal lineTotal = product.getUnitPriceInr().multiply(BigDecimal.valueOf(qty));
            totalAmount = totalAmount.add(lineTotal);

            SaleItemEntity saleItem = new SaleItemEntity();
            saleItem.setStoreId(ctx.storeId());
            saleItem.setProductId(product.getId());
            saleItem.setProductNameSnapshot(product.getName());
            saleItem.setQuantity(qty);
            saleItem.setUnitPriceInr(product.getUnitPriceInr());
            saleItem.setLineTotalInr(lineTotal);
            pendingItems.add(saleItem);
        }

        CustomerEntity customer = null;
        String customerLabel = StringUtils.hasText(request.customerLabel())
            ? request.customerLabel().trim()
            : "Walk-in Customer";

        if (request.customerId() != null) {
            customer = customerRepository.findByIdAndStoreIdForUpdate(request.customerId(), ctx.storeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                    "CUSTOMER_NOT_FOUND",
                    "Customer not found: " + request.customerId()
                ));
            customerLabel = StringUtils.hasText(customer.getShopName()) ? customer.getShopName() : customer.getName();
        } else if ("UDHAAR".equals(paymentMode)) {
            throw new BusinessValidationException(
                "CUSTOMER_REQUIRED_FOR_UDHAAR",
                "customerId is required when paymentMode is UDHAAR"
            );
        }

        boolean requiresCreditOverride = customer != null
            && "UDHAAR".equals(paymentMode)
            && customer.getCurrentBalanceInr().add(totalAmount).compareTo(customer.getCreditLimitInr()) > 0;

        SaleEntity sale = new SaleEntity();
        sale.setStoreId(ctx.storeId());
        sale.setBillNumber(generateBillNumber(ctx.storeId()));
        sale.setCustomerId(customer != null ? customer.getId() : null);
        sale.setCustomerLabel(customerLabel);
        sale.setPaymentMode(paymentMode);
        sale.setChannel(channel);
        sale.setTotalAmountInr(totalAmount);
        sale.setStatus(requiresCreditOverride ? "PENDING_APPROVAL" : "COMPLETED");
        sale.setIdempotencyKey(idempotencyKey);
        sale.setIdempotencyHash(idempotencyKey != null ? payloadHash : null);

        SaleEntity savedSale = saleRepository.save(sale);
        for (SaleItemEntity item : pendingItems) {
            item.setSaleId(savedSale.getId());
        }
        List<SaleItemEntity> savedItems = saleItemRepository.saveAll(pendingItems);

        UUID approvalRequestId = null;
        if (requiresCreditOverride) {
            BigDecimal projectedBalance = customer.getCurrentBalanceInr().add(totalAmount);
            ApprovalRequestEntity approval = new ApprovalRequestEntity();
            approval.setStoreId(ctx.storeId());
            approval.setRequestType("CREDIT_LIMIT_OVERRIDE");
            approval.setReferenceId(savedSale.getId());
            approval.setTitle(customerLabel);
            approval.setSubtitle(
                "Current ₹" + customer.getCurrentBalanceInr() + " / ₹" + customer.getCreditLimitInr()
                    + " limit • Bill " + savedSale.getBillNumber() + " (+₹" + totalAmount + ", total ₹" + projectedBalance + ")"
            );
            approval.setAmountInr(totalAmount);
            approval.setLimitInr(customer.getCreditLimitInr());
            approval.setStatus("PENDING");
            ApprovalRequestEntity savedApproval = approvalRequestRepository.save(approval);
            approvalRequestId = savedApproval.getId();

            activityService.recordSuccess(
                ctx,
                "APPROVAL_SUBMITTED",
                "SALE",
                savedSale.getId(),
                "Sale " + savedSale.getBillNumber() + " (₹" + totalAmount
                    + ") placed in PENDING_APPROVAL for credit-limit override"
            );
        } else {
            for (Map.Entry<UUID, Integer> entry : requestedQuantities.entrySet()) {
                ProductEntity product = productById.get(entry.getKey());
                product.setStockQty(product.getStockQty() - entry.getValue());
            }
            productRepository.saveAll(lockedProducts);

            if ("UDHAAR".equals(paymentMode)) {
                udhaarService.applySaleCredit(
                    ctx,
                    customer.getId(),
                    totalAmount,
                    savedSale.getId(),
                    "Credit sale " + savedSale.getBillNumber()
                );
            }

            activityService.recordSuccess(
                ctx,
                "SALE_CREATED",
                "SALE",
                savedSale.getId(),
                "Created sale " + savedSale.getBillNumber() + " for ₹" + totalAmount + " (" + paymentMode + ")"
            );
        }

        List<SaleItemResponse> itemResponses = savedItems.stream().map(SaleItemResponse::from).toList();
        return toResponse(savedSale, itemResponses, approvalRequestId, false);
    }

    @Transactional(readOnly = true)
    public SaleResponse getSale(StoreContext ctx, UUID saleId) {
        SaleEntity sale = saleRepository.findByIdAndStoreId(saleId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("SALE_NOT_FOUND", "Sale not found: " + saleId));
        List<SaleItemResponse> items = saleItemRepository.findByStoreIdAndSaleId(ctx.storeId(), sale.getId())
            .stream()
            .map(SaleItemResponse::from)
            .toList();
        return toResponse(sale, items, null, false);
    }

    @Transactional(readOnly = true)
    public Page<SaleResponse> listSales(
        StoreContext ctx,
        String paymentMode,
        String status,
        Instant fromTime,
        Instant toTime,
        Pageable pageable
    ) {
        String normalizedMode = StringUtils.hasText(paymentMode) ? paymentMode.trim().toUpperCase() : null;
        String normalizedStatus = StringUtils.hasText(status) ? status.trim().toUpperCase() : null;
        Page<SaleEntity> sales = saleRepository.findFiltered(
            ctx.storeId(),
            normalizedMode,
            normalizedStatus,
            fromTime,
            toTime,
            pageable
        );
        return sales.map(sale -> {
            List<SaleItemResponse> items = saleItemRepository.findByStoreIdAndSaleId(ctx.storeId(), sale.getId())
                .stream()
                .map(SaleItemResponse::from)
                .toList();
            return toResponse(sale, items, null, false);
        });
    }

    @Transactional(readOnly = true)
    public List<SaleResponse> getRecentSales(StoreContext ctx, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 50);
        return listSales(ctx, null, null, null, null, PageRequest.of(0, safeLimit)).getContent();
    }

    @Transactional
    public CancelSaleResponse cancelSale(
        StoreContext ctx,
        UUID saleId,
        CancelSaleRequest request,
        String headerIdempotencyKey
    ) {
        if (!ctx.isOwner()) {
            throw new ForbiddenAccessException(
                "UNAUTHORIZED_SALE_REVERSAL",
                "Only store owners are authorized to cancel or reverse completed sales"
            );
        }
        if (request == null || !StringUtils.hasText(request.reason())) {
            throw new BusinessValidationException("MISSING_CANCELLATION_REASON", "Cancellation reason is required");
        }
        String trimmedReason = request.reason().trim();
        String idempotencyKey = resolveIdempotencyKey(headerIdempotencyKey, request.idempotencyKey());

        if (idempotencyKey != null) {
            Optional<SaleEntity> existingKeySale = saleRepository.findByStoreIdAndReversalIdempotencyKey(
                ctx.storeId(),
                idempotencyKey
            );
            if (existingKeySale.isPresent() && !existingKeySale.get().getId().equals(saleId)) {
                throw new BusinessConflictException(
                    "IDEMPOTENCY_KEY_CONFLICT",
                    "Idempotency key already used for reversing a different sale"
                );
            }
        }

        SaleEntity sale = saleRepository.findByIdAndStoreIdForUpdate(saleId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("SALE_NOT_FOUND", "Sale not found: " + saleId));

        List<SaleItemEntity> saleItems = saleItemRepository.findByStoreIdAndSaleId(ctx.storeId(), sale.getId());
        List<SaleItemResponse> itemResponses = saleItems.stream().map(SaleItemResponse::from).toList();

        if ("CANCELLED".equals(sale.getStatus())) {
            if (idempotencyKey != null && idempotencyKey.equals(sale.getReversalIdempotencyKey())) {
                return new CancelSaleResponse(
                    toResponse(sale, itemResponses, null, true),
                    false,
                    0,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    "Sale was already cancelled (idempotent replay); no duplicate stock or ledger changes applied.",
                    true
                );
            }
            String who = StringUtils.hasText(sale.getCancelledBy()) ? sale.getCancelledBy() : "owner";
            throw new BusinessConflictException(
                "SALE_ALREADY_CANCELLED",
                "Sale " + sale.getBillNumber() + " has already been cancelled by " + who
            );
        }

        if (!"COMPLETED".equals(sale.getStatus())) {
            throw new BusinessConflictException(
                "SALE_NOT_CANCELLABLE",
                "Only COMPLETED sales can be cancelled/reversed (current status: " + sale.getStatus() + ")"
            );
        }

        // Restore stock atomically under deterministic UUID lock order
        Map<UUID, Integer> qtyByProduct = new LinkedHashMap<>();
        int totalUnitsRestored = 0;
        for (SaleItemEntity item : saleItems) {
            qtyByProduct.merge(item.getProductId(), item.getQuantity(), Integer::sum);
            totalUnitsRestored += item.getQuantity();
        }
        if (!qtyByProduct.isEmpty()) {
            List<UUID> sortedProductIds = qtyByProduct.keySet().stream()
                .sorted(Comparator.naturalOrder())
                .toList();
            List<ProductEntity> lockedProducts = productRepository
                .findAllByStoreIdAndIdInForUpdate(ctx.storeId(), sortedProductIds);
            Map<UUID, ProductEntity> productMap = lockedProducts.stream()
                .collect(Collectors.toMap(ProductEntity::getId, p -> p));
            for (Map.Entry<UUID, Integer> entry : qtyByProduct.entrySet()) {
                ProductEntity prod = productMap.get(entry.getKey());
                if (prod != null) {
                    prod.setStockQty(prod.getStockQty() + entry.getValue());
                }
            }
            productRepository.saveAll(lockedProducts);
        }

        BigDecimal creditReversed = BigDecimal.ZERO;
        BigDecimal excessPaid = BigDecimal.ZERO;
        String settlementNote;
        if ("UDHAAR".equals(sale.getPaymentMode()) && sale.getCustomerId() != null) {
            UdhaarService.CreditReversalOutcome outcome = udhaarService.reverseSaleCredit(
                ctx,
                sale.getCustomerId(),
                sale.getTotalAmountInr(),
                sale.getId(),
                sale.getBillNumber(),
                trimmedReason
            );
            creditReversed = outcome.reversedDebtInr();
            excessPaid = outcome.excessAlreadyPaidInr();
            if (excessPaid.compareTo(BigDecimal.ZERO) > 0) {
                settlementNote = "Reversed ₹" + creditReversed + " on Udhaar ledger. ₹" + excessPaid
                    + " had already been covered by customer payments (payment history preserved; settle excess manually offline — no automated external refund integrated).";
            } else {
                settlementNote = "Reversed ₹" + creditReversed
                    + " Udhaar credit via compensating ledger entry and restored stock.";
            }
        } else {
            settlementNote = "Sale cancelled in store records (" + sale.getPaymentMode()
                + ") and stock restored. Process any customer refund manually offline (no automated payment gateway refund is integrated).";
        }

        sale.setStatus("CANCELLED");
        sale.setCancelledAt(Instant.now());
        sale.setCancelledBy(ctx.actorName());
        sale.setCancellationReason(trimmedReason);
        sale.setReversalIdempotencyKey(idempotencyKey);
        SaleEntity savedCancelled = saleRepository.save(sale);

        activityService.recordSuccess(
            ctx,
            "SALE_CANCELLED",
            "SALE",
            savedCancelled.getId(),
            "Cancelled sale " + savedCancelled.getBillNumber()
                + " (₹" + savedCancelled.getTotalAmountInr() + ", " + savedCancelled.getPaymentMode()
                + ", restored " + totalUnitsRestored + " units) — " + trimmedReason
        );

        return new CancelSaleResponse(
            toResponse(savedCancelled, itemResponses, null, false),
            totalUnitsRestored > 0,
            totalUnitsRestored,
            creditReversed,
            excessPaid,
            settlementNote,
            false
        );
    }

    @Transactional(readOnly = true)
    public SaleDtos.SaleSummaryResponse getSummary(StoreContext ctx) {
        return getSummary(ctx, "TOTAL", null, null, null);
    }

    @Transactional(readOnly = true)
    public SaleDtos.SaleSummaryResponse getSummary(
        StoreContext ctx,
        String scope,
        Instant fromTime,
        Instant toTime,
        String timeZoneId
    ) {
        String normalizedScope = StringUtils.hasText(scope) ? scope.trim().toUpperCase() : "TOTAL";
        if (!"TODAY".equals(normalizedScope) && !"TOTAL".equals(normalizedScope)) {
            throw new BusinessValidationException("INVALID_SALES_SCOPE", "Sales scope must be TODAY or TOTAL");
        }

        Instant effectiveFrom = fromTime;
        Instant effectiveTo = toTime;
        if ("TODAY".equals(normalizedScope) && effectiveFrom == null && effectiveTo == null) {
            ZoneId zone = resolveZone(timeZoneId);
            LocalDate today = LocalDate.now(zone);
            effectiveFrom = today.atStartOfDay(zone).toInstant();
            effectiveTo = today.plusDays(1).atStartOfDay(zone).toInstant().minusNanos(1);
        } else if ("TOTAL".equals(normalizedScope)) {
            effectiveFrom = null;
            effectiveTo = null;
        }

        long completedCount = saleRepository.countByStoreAndStatusInRange(
            ctx.storeId(), "COMPLETED", effectiveFrom, effectiveTo
        );
        BigDecimal upiCompleted = nonNullAmount(saleRepository.sumTotalByStoreAndStatusAndPaymentModeInRange(
            ctx.storeId(), "COMPLETED", "UPI", effectiveFrom, effectiveTo
        ));
        BigDecimal cashCompleted = nonNullAmount(saleRepository.sumTotalByStoreAndStatusAndPaymentModeInRange(
            ctx.storeId(), "COMPLETED", "CASH", effectiveFrom, effectiveTo
        ));
        BigDecimal udhaarCompleted = nonNullAmount(saleRepository.sumTotalByStoreAndStatusAndPaymentModeInRange(
            ctx.storeId(), "COMPLETED", "UDHAAR", effectiveFrom, effectiveTo
        ));
        BigDecimal completedTotal = upiCompleted.add(cashCompleted).add(udhaarCompleted);

        long pendingCount = saleRepository.countByStoreAndStatusInRange(
            ctx.storeId(), "PENDING_APPROVAL", effectiveFrom, effectiveTo
        );
        BigDecimal pendingCreditTotal = nonNullAmount(saleRepository.sumTotalByStoreAndStatusAndPaymentModeInRange(
            ctx.storeId(), "PENDING_APPROVAL", "UDHAAR", effectiveFrom, effectiveTo
        ));
        BigDecimal udhaarCollected = nonNullAmount(
            udhaarService.getTotalCollectedPayments(ctx, effectiveFrom, effectiveTo)
        );
        BigDecimal outstandingUdhaar = nonNullAmount(udhaarService.getTotalOutstandingBalance(ctx));
        BigDecimal moneyCollectedTotal = cashCompleted.add(upiCompleted).add(udhaarCollected);
        long cancelledCount = saleRepository.countByStoreAndStatusInRange(
            ctx.storeId(), "CANCELLED", effectiveFrom, effectiveTo
        );
        BigDecimal cancelledTotal = nonNullAmount(saleRepository.sumTotalByStoreAndStatusAndPaymentModeInRange(
            ctx.storeId(), "CANCELLED", null, effectiveFrom, effectiveTo
        ));

        return new SaleDtos.SaleSummaryResponse(
            completedCount,
            completedTotal,
            upiCompleted,
            cashCompleted,
            udhaarCompleted,
            pendingCount,
            pendingCreditTotal,
            udhaarCollected,
            outstandingUdhaar,
            moneyCollectedTotal,
            cancelledCount,
            cancelledTotal
        );
    }

    private ZoneId resolveZone(String timeZoneId) {
        if (StringUtils.hasText(timeZoneId)) {
            try {
                return ZoneId.of(timeZoneId.trim());
            } catch (Exception ignored) {
                // Fall back to default Indian Standard Time when caller passes invalid zone
            }
        }
        return ZoneId.of("Asia/Kolkata");
    }

    private BigDecimal nonNullAmount(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    private UUID resolveStoreProductId(UUID storeId, SaleItemRequest item) {
        if (item.productId() != null) {
            if (!productRepository.existsByIdAndStoreId(item.productId(), storeId)) {
                throw new ResourceNotFoundException(
                    "PRODUCT_NOT_FOUND",
                    "Product not found in store: " + item.productId()
                );
            }
            return item.productId();
        }
        if (StringUtils.hasText(item.sku())) {
            String normalizedSku = item.sku().trim().toUpperCase();
            return productRepository.findIdByStoreIdAndSku(storeId, normalizedSku)
                .orElseThrow(() -> new BusinessValidationException(
                    "INVALID_SKU",
                    "Product SKU '" + normalizedSku + "' does not exist in this store"
                ));
        }
        throw new BusinessValidationException("MISSING_PRODUCT_REF", "Each sale item requires productId or sku");
    }

    private String generateBillNumber(UUID storeId) {
        long nextSeq = 1001L + saleRepository.countByStoreId(storeId);
        return "BILL-" + nextSeq + "-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
    }

    private String computeRequestHash(CreateSaleRequest request, String paymentMode, String channel) {
        String itemsKey = request.items().stream()
            .map(i -> (i.productId() != null ? i.productId().toString() : i.sku().trim().toUpperCase()) + ":" + i.quantity())
            .sorted()
            .collect(Collectors.joining(","));
        return HashUtil.sha256(
            (request.customerId() != null ? request.customerId().toString() : "WALKIN")
                + "|" + paymentMode + "|" + channel + "|" + itemsKey
        );
    }

    private String resolveIdempotencyKey(String headerKey, String bodyKey) {
        if (StringUtils.hasText(headerKey)) {
            return headerKey.trim();
        }
        return StringUtils.hasText(bodyKey) ? bodyKey.trim() : null;
    }

    private SaleResponse toResponse(
        SaleEntity sale,
        List<SaleItemResponse> items,
        UUID approvalRequestId,
        boolean duplicateReplay
    ) {
        return new SaleResponse(
            sale.getId(),
            sale.getStoreId(),
            sale.getBillNumber(),
            sale.getCustomerId(),
            sale.getCustomerLabel(),
            sale.getPaymentMode(),
            sale.getChannel(),
            sale.getTotalAmountInr(),
            sale.getStatus(),
            approvalRequestId,
            items,
            sale.getCreatedAt(),
            duplicateReplay,
            sale.getCancelledAt(),
            sale.getCancelledBy(),
            sale.getCancellationReason()
        );
    }
}
