package com.vyaparvoice.purchaseorder;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PurchaseOrderItemRepository extends JpaRepository<PurchaseOrderItemEntity, UUID> {

    List<PurchaseOrderItemEntity> findByStoreIdAndPurchaseOrderId(UUID storeId, UUID purchaseOrderId);

    void deleteByStoreIdAndPurchaseOrderId(UUID storeId, UUID purchaseOrderId);
}
