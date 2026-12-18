package com.vyaparvoice.purchaseorder;

import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.StoreContextResolver;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.CreateSupplierRequest;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.SupplierResponse;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.UpdateSupplierRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/suppliers")
@Tag(name = "Suppliers", description = "Wholesaler and distributor directory")
public class SupplierController {

    private final SupplierService supplierService;
    private final StoreContextResolver storeContextResolver;

    public SupplierController(SupplierService supplierService, StoreContextResolver storeContextResolver) {
        this.supplierService = supplierService;
        this.storeContextResolver = storeContextResolver;
    }

    @GetMapping
    @Operation(summary = "List or search suppliers for the current store")
    public List<SupplierResponse> listSuppliers(
        HttpServletRequest request,
        @RequestParam(value = "q", required = false) String query
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return StringUtils.hasText(query)
            ? supplierService.searchSuppliers(ctx, query)
            : supplierService.listSuppliers(ctx);
    }

    @GetMapping("/search")
    @Operation(summary = "Search suppliers by partial business name, contact name, phone, or address")
    public List<SupplierResponse> searchSuppliers(
        HttpServletRequest request,
        @RequestParam("q") String query
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return supplierService.searchSuppliers(ctx, query);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Retrieve supplier details")
    public SupplierResponse getSupplier(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return supplierService.getSupplier(ctx, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a new supplier in the current store")
    public SupplierResponse createSupplier(
        HttpServletRequest request,
        @Valid @RequestBody CreateSupplierRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return supplierService.createSupplier(ctx, body);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update an existing supplier in the current store")
    public SupplierResponse updateSupplier(
        HttpServletRequest request,
        @PathVariable UUID id,
        @Valid @RequestBody UpdateSupplierRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return supplierService.updateSupplier(ctx, id, body);
    }
}
