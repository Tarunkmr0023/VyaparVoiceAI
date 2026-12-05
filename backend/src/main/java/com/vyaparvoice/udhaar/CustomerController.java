package com.vyaparvoice.udhaar;

import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.StoreContextResolver;
import com.vyaparvoice.udhaar.UdhaarDtos.BalanceResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.CreateCustomerRequest;
import com.vyaparvoice.udhaar.UdhaarDtos.CreditResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.CustomerResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.LedgerEntryResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.PaymentReceiptResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.RecordCreditRequest;
import com.vyaparvoice.udhaar.UdhaarDtos.RecordPaymentRequest;
import com.vyaparvoice.udhaar.UdhaarDtos.UpdateCustomerRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/customers")
@Tag(name = "Customers & Udhaar", description = "Customer khata accounts, immutable ledger entries, credits, and payments")
public class CustomerController {

    private final UdhaarService udhaarService;
    private final StoreContextResolver storeContextResolver;

    public CustomerController(UdhaarService udhaarService, StoreContextResolver storeContextResolver) {
        this.udhaarService = udhaarService;
        this.storeContextResolver = storeContextResolver;
    }

    @GetMapping
    @Operation(summary = "List udhaar customers for the current store")
    public Page<CustomerResponse> listCustomers(
        HttpServletRequest request,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "50") int size
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
        return udhaarService.listCustomers(ctx, pageable);
    }

    @GetMapping("/search")
    @Operation(summary = "Search customers by name, shop name, or phone")
    public List<CustomerResponse> searchCustomers(HttpServletRequest request, @RequestParam("q") String query) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return udhaarService.searchCustomers(ctx, query);
    }

    @GetMapping("/payments/recent")
    @Operation(summary = "Retrieve recent udhaar payments for the current store")
    public List<LedgerEntryResponse> recentPayments(
        HttpServletRequest request,
        @RequestParam(defaultValue = "20") int limit
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return udhaarService.getRecentPayments(ctx, limit);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Retrieve customer details")
    public CustomerResponse getCustomer(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return udhaarService.getCustomer(ctx, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a new udhaar customer account for the current store")
    public CustomerResponse createCustomer(
        HttpServletRequest request,
        @Valid @RequestBody CreateCustomerRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return udhaarService.createCustomer(ctx, body);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update customer profile details and credit limit without overwriting balance")
    public CustomerResponse updateCustomer(
        HttpServletRequest request,
        @PathVariable UUID id,
        @Valid @RequestBody UpdateCustomerRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return udhaarService.updateCustomer(ctx, id, body);
    }

    @GetMapping("/{id}/balance")
    @Operation(summary = "Retrieve customer outstanding balance with ledger reconciliation status")
    public BalanceResponse getBalance(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return udhaarService.getBalance(ctx, id);
    }

    @GetMapping("/{id}/ledger")
    @Operation(summary = "Retrieve immutable customer ledger history")
    public Page<LedgerEntryResponse> getLedger(
        HttpServletRequest request,
        @PathVariable UUID id,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "50") int size
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
        return udhaarService.getLedgerHistory(ctx, id, pageable);
    }

    @PostMapping("/{id}/credits")
    @Operation(summary = "Record a credit transaction or create a credit-limit override approval request")
    public ResponseEntity<CreditResponse> recordCredit(
        HttpServletRequest request,
        @PathVariable UUID id,
        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
        @Valid @RequestBody RecordCreditRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        CreditResponse response = udhaarService.recordCredit(ctx, id, body, idempotencyKey);
        HttpStatus status = "PENDING_APPROVAL".equals(response.status()) ? HttpStatus.ACCEPTED : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(response);
    }

    @PostMapping("/{id}/payments")
    @Operation(summary = "Record a full or partial udhaar payment idempotently")
    public ResponseEntity<PaymentReceiptResponse> recordPayment(
        HttpServletRequest request,
        @PathVariable UUID id,
        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
        @Valid @RequestBody RecordPaymentRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        PaymentReceiptResponse response = udhaarService.recordPayment(ctx, id, body, idempotencyKey);
        HttpStatus status = response.duplicateReplay() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(response);
    }
}
