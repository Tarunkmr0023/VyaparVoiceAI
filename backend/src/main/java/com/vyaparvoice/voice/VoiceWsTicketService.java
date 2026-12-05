package com.vyaparvoice.voice;

import com.vyaparvoice.auth.AuthDtos.WsTicketResponse;
import com.vyaparvoice.common.HashUtil;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.UnauthorizedAccessException;
import com.vyaparvoice.security.AuthProperties;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class VoiceWsTicketService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final VoiceWsTicketRepository ticketRepository;
    private final StoreRepository storeRepository;
    private final AuthProperties authProperties;

    public VoiceWsTicketService(
        VoiceWsTicketRepository ticketRepository,
        StoreRepository storeRepository,
        AuthProperties authProperties
    ) {
        this.ticketRepository = ticketRepository;
        this.storeRepository = storeRepository;
        this.authProperties = authProperties;
    }

    @Transactional
    public WsTicketResponse issueTicket(StoreContext ctx) {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        String rawTicket = URL_ENCODER.encodeToString(bytes);
        long ttlSeconds = Math.max(5L, authProperties.getWsTicketTtlSeconds());

        VoiceWsTicketEntity entity = new VoiceWsTicketEntity();
        entity.setStoreId(ctx.storeId());
        entity.setTicketHash(HashUtil.sha256(rawTicket));
        entity.setExpiresAt(Instant.now().plusSeconds(ttlSeconds));
        ticketRepository.save(entity);

        return new WsTicketResponse(rawTicket, ttlSeconds, ctx.storeId());
    }

    @Transactional
    public StoreContext consumeTicket(String rawTicket) {
        if (!StringUtils.hasText(rawTicket)) {
            throw new UnauthorizedAccessException("MISSING_WS_TICKET", "WebSocket authentication ticket is required");
        }
        String hash = HashUtil.sha256(rawTicket.trim());
        Instant now = Instant.now();
        int updated = ticketRepository.consumeValidTicket(hash, now);
        if (updated != 1) {
            throw new UnauthorizedAccessException(
                "INVALID_OR_EXPIRED_WS_TICKET",
                "WebSocket authentication ticket is invalid, expired, revoked, or already used"
            );
        }

        VoiceWsTicketEntity ticket = ticketRepository.findByTicketHash(hash)
            .orElseThrow(() -> new UnauthorizedAccessException("INVALID_WS_TICKET", "WebSocket ticket not found"));
        StoreEntity store = storeRepository.findById(ticket.getStoreId())
            .orElseThrow(() -> new UnauthorizedAccessException("INVALID_STORE_SESSION", "Authenticated store not found"));

        return new StoreContext(
            store.getId(),
            store.getOwnerName(),
            StoreContext.ROLE_OWNER,
            "VOICE_WS"
        );
    }

    @Transactional
    public void revokeActiveTicketsForStore(UUID storeId) {
        ticketRepository.revokeActiveByStoreId(storeId, Instant.now());
    }
}
