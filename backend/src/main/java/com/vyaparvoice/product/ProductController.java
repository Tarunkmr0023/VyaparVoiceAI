package com.vyaparvoice.product;

import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.StoreContextResolver;
import com.vyaparvoice.product.ProductDtos.CreateProductRequest;
import com.vyaparvoice.product.ProductDtos.ProductResponse;
import com.vyaparvoice.product.ProductDtos.ProductSearchResponse;
import com.vyaparvoice.product.ProductDtos.StockAdjustmentRequest;
import com.vyaparvoice.product.ProductDtos.StockLevelResponse;
import com.vyaparvoice.product.ProductDtos.UpdateProductRequest;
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
@RequestMapping("/api/v1/products")
@Tag(name = "Products & Inventory", description = "Catalog lookup, variant-safe search, and controlled stock operations")
public class ProductController {

    private final ProductService productService;
    private final StoreContextResolver storeContextResolver;

    public ProductController(ProductService productService, StoreContextResolver storeContextResolver) {
        this.productService = productService;
        this.storeContextResolver = storeContextResolver;
    }

    @GetMapping
    @Operation(summary = "List products for the current store")
    public Page<ProductResponse> listProducts(
        HttpServletRequest request,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "50") int size
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
        return productService.listProducts(ctx, pageable);
    }

    @GetMapping("/search")
    @Operation(summary = "Search products by partial name, SKU, or alias without auto-selecting variants")
    public ProductSearchResponse searchProducts(
        HttpServletRequest request,
        @RequestParam("q") String query
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return productService.searchProducts(ctx, query);
    }

    @GetMapping("/low-stock")
    @Operation(summary = "List products at or below reorder threshold")
    public List<ProductResponse> listLowStock(HttpServletRequest request) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return productService.getLowStockProducts(ctx);
    }

    @GetMapping("/out-of-stock")
    @Operation(summary = "List out-of-stock products (stock quantity <= 0)")
    public List<ProductResponse> listOutOfStock(HttpServletRequest request) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return productService.listOutOfStockProducts(ctx);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Retrieve product details by ID")
    public ProductResponse getProduct(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return productService.getProduct(ctx, id);
    }

    @GetMapping("/{id}/stock")
    @Operation(summary = "Retrieve current stock level for a product")
    public StockLevelResponse getStockLevel(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return productService.getStockLevel(ctx, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a new product in the current store")
    public ProductResponse createProduct(
        HttpServletRequest request,
        @Valid @RequestBody CreateProductRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return productService.createProduct(ctx, body);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update product details and optional aliases without mutating stock quantity")
    public ProductResponse updateProduct(
        HttpServletRequest request,
        @PathVariable UUID id,
        @Valid @RequestBody UpdateProductRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return productService.updateProduct(ctx, id, body);
    }

    @PostMapping("/{id}/stock-adjustments")
    @Operation(summary = "Apply a controlled stock adjustment")
    public ProductResponse adjustStock(
        HttpServletRequest request,
        @PathVariable UUID id,
        @Valid @RequestBody StockAdjustmentRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return productService.adjustStock(ctx, id, body);
    }
}
