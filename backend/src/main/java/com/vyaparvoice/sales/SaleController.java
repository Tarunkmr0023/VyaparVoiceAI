package com.vyaparvoice.sales;

import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.StoreContextResolver;
import com.vyaparvoice.sales.SaleDtos.CancelSaleRequest;
import com.vyaparvoice.sales.SaleDtos.CancelSaleResponse;
import com.vyaparvoice.sales.SaleDtos.CreateSaleRequest;
import com.vyaparvoice.sales.SaleDtos.SaleResponse;
import com.vyaparvoice.sales.SaleDtos.SaleSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sales")
@Tag(name = "Sales", description = "Atomic billing, server-side total calculation, and inventory deduction")
public class SaleController {

    private final SaleService saleService;
    private final StoreContextResolver storeContextResolver;

    public SaleController(SaleService saleService, StoreContextResolver storeContextResolver) {
        this.saleService = saleService;
        this.storeContextResolver = storeContextResolver;
    }

    @PostMapping
    @Operation(summary = "Create a sale with atomic stock deduction and idempotency support")
    public ResponseEntity<SaleResponse> createSale(
        HttpServletRequest request,
        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
        @Valid @RequestBody CreateSaleRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        SaleResponse response = saleService.createSale(ctx, body, idempotencyKey);
        HttpStatus status = response.duplicateReplay()
            ? HttpStatus.OK
            : ("PENDING_APPROVAL".equals(response.status()) ? HttpStatus.ACCEPTED : HttpStatus.CREATED);
        return ResponseEntity.status(status).body(response);
    }

    @GetMapping
    @Operation(summary = "List sales with pagination and filters")
    public Page<SaleResponse> listSales(
        HttpServletRequest request,
        @RequestParam(required = false) String paymentMode,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
        return saleService.listSales(ctx, paymentMode, status, from, to, pageable);
    }

    @GetMapping("/summary")
    @Operation(summary = "Retrieve completed sales breakdown across UPI, Cash, Udhaar, and money collected for TODAY or TOTAL")
    public SaleSummaryResponse getSummary(
        HttpServletRequest request,
        @RequestParam(required = false, defaultValue = "TOTAL") String scope,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @RequestParam(required = false) String tz
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return saleService.getSummary(ctx, scope, from, to, tz);
    }

    @GetMapping("/recent")
    @Operation(summary = "Retrieve most recent sales")
    public List<SaleResponse> recentSales(
        HttpServletRequest request,
        @RequestParam(defaultValue = "10") int limit
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return saleService.getRecentSales(ctx, limit);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Retrieve sale details and line items by ID")
    public SaleResponse getSale(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return saleService.getSale(ctx, id);
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel and reverse a completed sale with atomic stock restoration and udhaar ledger adjustment")
    public ResponseEntity<CancelSaleResponse> cancelSale(
        HttpServletRequest request,
        @PathVariable UUID id,
        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
        @Valid @RequestBody CancelSaleRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        CancelSaleResponse response = saleService.cancelSale(ctx, id, body, idempotencyKey);
        return ResponseEntity.ok(response);
    }
}
