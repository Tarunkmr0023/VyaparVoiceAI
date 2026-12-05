package com.vyaparvoice.product;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.common.BusinessConflictException;
import com.vyaparvoice.common.BusinessValidationException;
import com.vyaparvoice.common.ResourceNotFoundException;
import com.vyaparvoice.common.SearchQueryMatcher;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductDtos.CreateProductRequest;
import com.vyaparvoice.product.ProductDtos.ProductResponse;
import com.vyaparvoice.product.ProductDtos.ProductSearchResponse;
import com.vyaparvoice.product.ProductDtos.StockAdjustmentRequest;
import com.vyaparvoice.product.ProductDtos.StockLevelResponse;
import com.vyaparvoice.product.ProductDtos.UpdateProductRequest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class ProductService {

    private final ProductRepository productRepository;
    private final ProductAliasRepository productAliasRepository;
    private final ActivityService activityService;

    public ProductService(
        ProductRepository productRepository,
        ProductAliasRepository productAliasRepository,
        ActivityService activityService
    ) {
        this.productRepository = productRepository;
        this.productAliasRepository = productAliasRepository;
        this.activityService = activityService;
    }

    @Transactional(readOnly = true)
    public Page<ProductResponse> listProducts(StoreContext ctx, Pageable pageable) {
        Page<ProductEntity> page = productRepository.findByStoreIdOrderByNameAsc(ctx.storeId(), pageable);
        Map<UUID, List<String>> aliasMap = loadAliasMap(ctx.storeId(), page.getContent());
        return page.map(p -> ProductResponse.from(p, aliasMap.getOrDefault(p.getId(), List.of())));
    }

    @Transactional(readOnly = true)
    public ProductSearchResponse searchProducts(StoreContext ctx, String query) {
        if (!StringUtils.hasText(query)) {
            throw new BusinessValidationException("EMPTY_SEARCH_QUERY", "Search query 'q' must not be blank");
        }
        String trimmed = query.trim();
        List<ProductEntity> storeProducts = productRepository.findByStoreIdOrderByNameAsc(ctx.storeId());
        Map<UUID, List<String>> aliasMap = loadAliasMap(ctx.storeId(), storeProducts);

        record ScoredProduct(ProductEntity entity, List<String> aliases, int score) {
        }

        List<ScoredProduct> scored = new ArrayList<>();
        for (ProductEntity product : storeProducts) {
            List<String> aliases = aliasMap.getOrDefault(product.getId(), List.of());
            List<String> primaryFields = List.of(
                product.getName(),
                product.getSku()
            );
            List<String> secondaryFields = new ArrayList<>(aliases.size() + 1);
            if (StringUtils.hasText(product.getCategory())) {
                secondaryFields.add(product.getCategory());
            }
            secondaryFields.addAll(aliases);

            int score = SearchQueryMatcher.scoreMatch(trimmed, primaryFields, secondaryFields);
            if (score > 0) {
                scored.add(new ScoredProduct(product, aliases, score));
            }
        }

        scored.sort(
            Comparator.comparingInt(ScoredProduct::score).reversed()
                .thenComparing(s -> s.entity().getName(), String.CASE_INSENSITIVE_ORDER)
        );

        List<ProductResponse> responses = scored.stream()
            .map(s -> ProductResponse.from(s.entity(), s.aliases()))
            .toList();
        return new ProductSearchResponse(trimmed, responses.size(), responses.size() > 1, responses);
    }

    @Transactional(readOnly = true)
    public ProductResponse getProduct(StoreContext ctx, UUID productId) {
        ProductEntity product = getStoreProductOrThrow(ctx.storeId(), productId);
        List<String> aliases = productAliasRepository.findByStoreIdAndProductId(ctx.storeId(), productId)
            .stream()
            .map(ProductAliasEntity::getAlias)
            .toList();
        return ProductResponse.from(product, aliases);
    }

    @Transactional(readOnly = true)
    public StockLevelResponse getStockLevel(StoreContext ctx, UUID productId) {
        ProductEntity product = getStoreProductOrThrow(ctx.storeId(), productId);
        return new StockLevelResponse(
            product.getId(),
            product.getSku(),
            product.getName(),
            product.getStockQty(),
            product.getReorderLevel(),
            product.getStockQty() <= product.getReorderLevel(),
            product.getUnitLabel()
        );
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> getLowStockProducts(StoreContext ctx) {
        List<ProductEntity> lowStock = productRepository.findLowStockByStoreId(ctx.storeId());
        Map<UUID, List<String>> aliasMap = loadAliasMap(ctx.storeId(), lowStock);
        return lowStock.stream()
            .map(p -> ProductResponse.from(p, aliasMap.getOrDefault(p.getId(), List.of())))
            .toList();
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> listOutOfStockProducts(StoreContext ctx) {
        List<ProductEntity> outOfStock = productRepository.findOutOfStockByStoreId(ctx.storeId());
        Map<UUID, List<String>> aliasMap = loadAliasMap(ctx.storeId(), outOfStock);
        return outOfStock.stream()
            .map(p -> ProductResponse.from(p, aliasMap.getOrDefault(p.getId(), List.of())))
            .toList();
    }

    @Transactional
    public ProductResponse createProduct(StoreContext ctx, CreateProductRequest request) {
        String normalizedSku = request.sku().trim().toUpperCase();
        if (productRepository.existsByStoreIdAndSkuIgnoreCase(ctx.storeId(), normalizedSku)) {
            throw new BusinessConflictException(
                "DUPLICATE_SKU",
                "Product with SKU '" + normalizedSku + "' already exists in this store"
            );
        }

        ProductEntity entity = new ProductEntity();
        entity.setStoreId(ctx.storeId());
        entity.setSku(normalizedSku);
        entity.setName(request.name().trim());
        entity.setCategory(StringUtils.hasText(request.category()) ? request.category().trim() : null);
        entity.setUnitLabel(request.unitLabel().trim());
        entity.setUnitPriceInr(request.unitPriceInr());
        entity.setStockQty(request.stockQty());
        entity.setReorderLevel(request.reorderLevel());

        ProductEntity saved = productRepository.save(entity);

        List<String> savedAliases = List.of();
        if (request.aliases() != null && !request.aliases().isEmpty()) {
            List<ProductAliasEntity> aliasEntities = request.aliases().stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .map(alias -> {
                    ProductAliasEntity aliasEntity = new ProductAliasEntity();
                    aliasEntity.setStoreId(ctx.storeId());
                    aliasEntity.setProductId(saved.getId());
                    aliasEntity.setAlias(alias);
                    return aliasEntity;
                })
                .toList();
            productAliasRepository.saveAll(aliasEntities);
            savedAliases = aliasEntities.stream().map(ProductAliasEntity::getAlias).toList();
        }

        activityService.recordSuccess(
            ctx,
            "PRODUCT_CREATED",
            "PRODUCT",
            saved.getId(),
            "Created product " + saved.getSku() + " (" + saved.getName() + ")"
        );
        return ProductResponse.from(saved, savedAliases);
    }

    @Transactional
    public ProductResponse updateProduct(StoreContext ctx, UUID productId, UpdateProductRequest request) {
        ProductEntity product = productRepository.findByIdAndStoreIdForUpdate(ctx.storeId(), productId)
            .orElseThrow(() -> new ResourceNotFoundException("PRODUCT_NOT_FOUND", "Product not found: " + productId));

        String normalizedSku = request.sku().trim().toUpperCase(Locale.ROOT);
        if (productRepository.existsByStoreIdAndSkuIgnoreCaseAndIdNot(ctx.storeId(), normalizedSku, productId)) {
            throw new BusinessConflictException(
                "DUPLICATE_SKU",
                "Product with SKU '" + normalizedSku + "' already exists in this store"
            );
        }

        // Preserve stockQty intentionally: stock changes must flow through adjustStock/sales so audit invariants hold.
        product.setSku(normalizedSku);
        product.setName(request.name().trim());
        product.setCategory(StringUtils.hasText(request.category()) ? request.category().trim() : null);
        product.setUnitLabel(request.unitLabel().trim());
        product.setUnitPriceInr(request.unitPriceInr());
        product.setReorderLevel(request.reorderLevel());
        ProductEntity saved = productRepository.save(product);

        List<String> aliases;
        if (request.aliases() != null) {
            productAliasRepository.deleteByStoreIdAndProductId(ctx.storeId(), productId);
            productAliasRepository.flush();
            List<String> sanitizedAliases = deduplicateAliases(request.aliases());
            if (!sanitizedAliases.isEmpty()) {
                List<ProductAliasEntity> aliasEntities = sanitizedAliases.stream()
                    .map(alias -> {
                        ProductAliasEntity aliasEntity = new ProductAliasEntity();
                        aliasEntity.setStoreId(ctx.storeId());
                        aliasEntity.setProductId(saved.getId());
                        aliasEntity.setAlias(alias);
                        return aliasEntity;
                    })
                    .toList();
                productAliasRepository.saveAll(aliasEntities);
            }
            aliases = sanitizedAliases;
        } else {
            aliases = productAliasRepository.findByStoreIdAndProductId(ctx.storeId(), productId)
                .stream()
                .map(ProductAliasEntity::getAlias)
                .toList();
        }

        activityService.recordSuccess(
            ctx,
            "PRODUCT_UPDATED",
            "PRODUCT",
            saved.getId(),
            "Updated product " + saved.getSku() + " (" + saved.getName() + ")"
        );
        return ProductResponse.from(saved, aliases);
    }

    private List<String> deduplicateAliases(List<String> rawAliases) {
        Map<String, String> unique = new LinkedHashMap<>();
        for (String raw : rawAliases) {
            if (!StringUtils.hasText(raw)) {
                continue;
            }
            String trimmed = raw.trim();
            if (trimmed.length() > 120) {
                trimmed = trimmed.substring(0, 120);
            }
            unique.putIfAbsent(trimmed.toLowerCase(Locale.ROOT), trimmed);
        }
        return List.copyOf(unique.values());
    }

    @Transactional
    public ProductResponse adjustStock(StoreContext ctx, UUID productId, StockAdjustmentRequest request) {
        if (request.quantityDelta() == 0) {
            throw new BusinessValidationException("INVALID_QUANTITY_DELTA", "Quantity delta must be non-zero");
        }

        ProductEntity product = productRepository.findByIdAndStoreIdForUpdate(ctx.storeId(), productId)
            .orElseThrow(() -> new ResourceNotFoundException("PRODUCT_NOT_FOUND", "Product not found: " + productId));

        int updatedStock = product.getStockQty() + request.quantityDelta();
        if (updatedStock < 0) {
            throw new BusinessConflictException(
                "INSUFFICIENT_STOCK",
                "Stock adjustment would result in negative stock for " + product.getName()
                    + " (available=" + product.getStockQty() + ", delta=" + request.quantityDelta() + ")"
            );
        }

        int previousStock = product.getStockQty();
        product.setStockQty(updatedStock);
        ProductEntity saved = productRepository.save(product);

        activityService.recordSuccess(
            ctx,
            "STOCK_ADJUSTED",
            "PRODUCT",
            saved.getId(),
            "Adjusted stock for " + saved.getSku() + " from " + previousStock + " to " + updatedStock
                + " (" + request.reason().trim() + ")"
        );

        List<String> aliases = productAliasRepository.findByStoreIdAndProductId(ctx.storeId(), productId)
            .stream()
            .map(ProductAliasEntity::getAlias)
            .toList();
        return ProductResponse.from(saved, aliases);
    }

    @Transactional(readOnly = true)
    public ProductEntity getStoreProductOrThrow(UUID storeId, UUID productId) {
        return productRepository.findByIdAndStoreId(productId, storeId)
            .orElseThrow(() -> new ResourceNotFoundException("PRODUCT_NOT_FOUND", "Product not found: " + productId));
    }

    private Map<UUID, List<String>> loadAliasMap(UUID storeId, List<ProductEntity> products) {
        if (products.isEmpty()) {
            return Collections.emptyMap();
        }
        List<UUID> productIds = products.stream().map(ProductEntity::getId).toList();
        return productAliasRepository.findByStoreIdAndProductIdIn(storeId, productIds).stream()
            .collect(Collectors.groupingBy(
                ProductAliasEntity::getProductId,
                Collectors.mapping(ProductAliasEntity::getAlias, Collectors.toList())
            ));
    }
}
