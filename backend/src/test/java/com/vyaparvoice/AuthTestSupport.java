package com.vyaparvoice;

import com.vyaparvoice.security.JwtTokenService;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import java.util.UUID;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

final class AuthTestSupport {

    static final UUID DEMO_STORE_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private AuthTestSupport() {
    }

    static RequestPostProcessor demoStoreAuth(JwtTokenService jwtTokenService, StoreRepository storeRepository) {
        return storeAuth(jwtTokenService, storeRepository, DEMO_STORE_ID);
    }

    static RequestPostProcessor storeAuth(
        JwtTokenService jwtTokenService,
        StoreRepository storeRepository,
        UUID storeId
    ) {
        StoreEntity store = storeRepository.findById(storeId)
            .orElseThrow(() -> new IllegalStateException("Test store not found: " + storeId));
        return storeAuth(jwtTokenService, store);
    }

    static RequestPostProcessor storeAuth(JwtTokenService jwtTokenService, StoreEntity store) {
        String token = jwtTokenService.issueToken(store).token();
        return request -> {
            if (request.getHeader("Authorization") == null) {
                request.addHeader("Authorization", "Bearer " + token);
            }
            if (request.getHeader("X-Store-Id") == null) {
                request.addHeader("X-Store-Id", store.getId().toString());
            }
            return request;
        };
    }
}
