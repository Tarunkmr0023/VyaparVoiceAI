package com.vyaparvoice.purchaseorder;

import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.StoreContextResolver;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.PurchaseOrderRequest;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.PurchaseOrderResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/purchase-orders")
@Tag(name = "Purchase Orders", description = "Supplier purchase order drafts, threshold enforcement, and submissions")
public class PurchaseOrderController {

    private final PurchaseOrderService purchaseOrderService;
    private final StoreContextResolver storeContextResolver;

    public PurchaseOrderController(
        PurchaseOrderService purchaseOrderService,
        StoreContextResolver storeContextResolver
    ) {
        this.purchaseOrderService = purchaseOrderService;
        this.storeContextResolver = storeContextResolver;
    }

    @GetMapping
    @Operation(summary = "List purchase orders with optional status filter")
    public Page<PurchaseOrderResponse> listOrders(
        HttpServletRequest request,
        @RequestParam(required = false) String status,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
        return purchaseOrderService.listOrders(ctx, status, pageable);
    }

    @PostMapping
    @Operation(summary = "Create a new purchase order draft idempotently")
    public ResponseEntity<PurchaseOrderResponse> createDraft(
        HttpServletRequest request,
        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
        @Valid @RequestBody PurchaseOrderRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        PurchaseOrderResponse response = purchaseOrderService.createDraft(ctx, body, idempotencyKey);
        return ResponseEntity.status(response.duplicateReplay() ? HttpStatus.OK : HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Retrieve purchase order details and items")
    public PurchaseOrderResponse getOrder(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return purchaseOrderService.getOrder(ctx, id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update items or supplier of a DRAFT purchase order")
    public PurchaseOrderResponse updateDraft(
        HttpServletRequest request,
        @PathVariable UUID id,
        @Valid @RequestBody PurchaseOrderRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return purchaseOrderService.updateDraft(ctx, id, body);
    }

    @PostMapping("/{id}/submit")
    @Operation(summary = "Submit a DRAFT purchase order for approval or threshold confirmation")
    public PurchaseOrderResponse submitOrder(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return purchaseOrderService.submitOrder(ctx, id);
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel a DRAFT or PENDING_APPROVAL purchase order")
    public PurchaseOrderResponse cancelOrder(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return purchaseOrderService.cancelOrder(ctx, id);
    }
}
