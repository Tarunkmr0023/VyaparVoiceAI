package com.vyaparvoice.sales;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SaleItemRepository extends JpaRepository<SaleItemEntity, UUID> {

    List<SaleItemEntity> findByStoreIdAndSaleId(UUID storeId, UUID saleId);
}
