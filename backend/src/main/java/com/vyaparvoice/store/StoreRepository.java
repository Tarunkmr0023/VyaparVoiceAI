package com.vyaparvoice.store;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StoreRepository extends JpaRepository<StoreEntity, UUID> {

    Optional<StoreEntity> findByLoginEmailIgnoreCase(String loginEmail);

    boolean existsByLoginEmailIgnoreCase(String loginEmail);
}
