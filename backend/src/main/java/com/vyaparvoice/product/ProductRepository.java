package com.vyaparvoice.product;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<ProductEntity, UUID> {

    List<ProductEntity> findByStoreIdOrderByNameAsc(UUID storeId);

    Page<ProductEntity> findByStoreIdOrderByNameAsc(UUID storeId, Pageable pageable);

    Optional<ProductEntity> findByIdAndStoreId(UUID id, UUID storeId);

    boolean existsByIdAndStoreId(UUID id, UUID storeId);

    Optional<ProductEntity> findByStoreIdAndSku(UUID storeId, String sku);

    @Query("SELECT p.id FROM ProductEntity p WHERE p.storeId = :storeId AND UPPER(p.sku) = UPPER(:sku)")
    Optional<UUID> findIdByStoreIdAndSku(@Param("storeId") UUID storeId, @Param("sku") String sku);

    boolean existsByStoreIdAndSkuIgnoreCase(UUID storeId, String sku);

    boolean existsByStoreIdAndSkuIgnoreCaseAndIdNot(UUID storeId, String sku, UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM ProductEntity p WHERE p.storeId = :storeId AND p.id = :id")
    Optional<ProductEntity> findByIdAndStoreIdForUpdate(@Param("storeId") UUID storeId, @Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM ProductEntity p WHERE p.storeId = :storeId AND p.id IN :ids ORDER BY p.id ASC")
    List<ProductEntity> findAllByStoreIdAndIdInForUpdate(
        @Param("storeId") UUID storeId,
        @Param("ids") Collection<UUID> ids
    );

    @Query("""
        SELECT p FROM ProductEntity p
        WHERE p.storeId = :storeId
          AND p.stockQty <= p.reorderLevel
        ORDER BY p.stockQty ASC, p.name ASC
        """)
    List<ProductEntity> findLowStockByStoreId(@Param("storeId") UUID storeId);

    @Query("""
        SELECT p FROM ProductEntity p
        WHERE p.storeId = :storeId
          AND p.stockQty <= 0
        ORDER BY p.name ASC
        """)
    List<ProductEntity> findOutOfStockByStoreId(@Param("storeId") UUID storeId);

    @Query("""
        SELECT DISTINCT p FROM ProductEntity p
        WHERE p.storeId = :storeId
          AND (
            LOWER(p.name) LIKE LOWER(CONCAT('%', :query, '%'))
            OR LOWER(p.sku) LIKE LOWER(CONCAT('%', :query, '%'))
            OR EXISTS (
                SELECT 1 FROM ProductAliasEntity a
                WHERE a.storeId = p.storeId
                  AND a.productId = p.id
                  AND LOWER(a.alias) LIKE LOWER(CONCAT('%', :query, '%'))
            )
          )
        ORDER BY p.name ASC
        """)
    List<ProductEntity> searchByStoreAndQuery(@Param("storeId") UUID storeId, @Param("query") String query);
}
