package com.vyaparvoice.udhaar;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerRepository extends JpaRepository<CustomerEntity, UUID> {

    List<CustomerEntity> findByStoreIdOrderByNameAsc(UUID storeId);

    Page<CustomerEntity> findByStoreIdOrderByCurrentBalanceInrDescNameAsc(UUID storeId, Pageable pageable);

    Optional<CustomerEntity> findByIdAndStoreId(UUID id, UUID storeId);

    boolean existsByStoreIdAndPhoneIgnoreCase(UUID storeId, String phone);

    boolean existsByStoreIdAndPhoneIgnoreCaseAndIdNot(UUID storeId, String phone, UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM CustomerEntity c WHERE c.id = :id AND c.storeId = :storeId")
    Optional<CustomerEntity> findByIdAndStoreIdForUpdate(@Param("id") UUID id, @Param("storeId") UUID storeId);

    @Query("""
        SELECT c FROM CustomerEntity c
        WHERE c.storeId = :storeId
          AND (
            LOWER(c.name) LIKE LOWER(CONCAT('%', :query, '%'))
            OR LOWER(COALESCE(c.shopName, '')) LIKE LOWER(CONCAT('%', :query, '%'))
            OR LOWER(COALESCE(c.phone, '')) LIKE LOWER(CONCAT('%', :query, '%'))
          )
        ORDER BY c.currentBalanceInr DESC, c.name ASC
        """)
    List<CustomerEntity> searchByStoreAndQuery(@Param("storeId") UUID storeId, @Param("query") String query);
}
