package com.vyaparvoice.voice;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VoiceWsTicketRepository extends JpaRepository<VoiceWsTicketEntity, UUID> {

    Optional<VoiceWsTicketEntity> findByTicketHash(String ticketHash);

    @Modifying
    @Query("""
        UPDATE VoiceWsTicketEntity t
        SET t.consumedAt = :now
        WHERE t.ticketHash = :ticketHash
          AND t.consumedAt IS NULL
          AND t.revokedAt IS NULL
          AND t.expiresAt > :now
        """)
    int consumeValidTicket(@Param("ticketHash") String ticketHash, @Param("now") Instant now);

    @Modifying
    @Query("""
        UPDATE VoiceWsTicketEntity t
        SET t.revokedAt = :now
        WHERE t.storeId = :storeId
          AND t.consumedAt IS NULL
          AND t.revokedAt IS NULL
        """)
    int revokeActiveByStoreId(@Param("storeId") UUID storeId, @Param("now") Instant now);
}
