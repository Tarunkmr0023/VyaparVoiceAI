package com.vyaparvoice.product;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductAliasRepository extends JpaRepository<ProductAliasEntity, UUID> {

    List<ProductAliasEntity> findByStoreIdAndProductId(UUID storeId, UUID productId);

    List<ProductAliasEntity> findByStoreIdAndProductIdIn(UUID storeId, List<UUID> productIds);

    void deleteByStoreIdAndProductId(UUID storeId, UUID productId);
}
