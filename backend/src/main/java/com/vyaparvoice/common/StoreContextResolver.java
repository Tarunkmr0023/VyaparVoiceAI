package com.vyaparvoice.common;

import com.vyaparvoice.security.AuthenticatedStorePrincipal;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Resolves the authenticated store context strictly from the verified JWT principal and PostgreSQL store record.
 * Client-supplied X-Actor-Name and X-Actor-Role headers are never trusted; X-Store-Id is verified to match
 * the authenticated store ID in the JWT.
 */
@Component
public class StoreContextResolver {

    public static final String STORE_HEADER = "X-Store-Id";

    private final StoreRepository storeRepository;

    public StoreContextResolver(StoreRepository storeRepository) {
        this.storeRepository = storeRepository;
    }

    public StoreContext resolve(HttpServletRequest request) {
        return resolveInternal(request, true);
    }

    public StoreContext resolveOptionalStoreHeader(HttpServletRequest request) {
        return resolveInternal(request, false);
    }

    private StoreContext resolveInternal(HttpServletRequest request, boolean requireStoreHeader) {
        AuthenticatedStorePrincipal principal = requireAuthenticatedPrincipal();
        String storeHeader = request.getHeader(STORE_HEADER);

        if (requireStoreHeader && !StringUtils.hasText(storeHeader)) {
            throw new BusinessValidationException("MISSING_STORE_ID", "X-Store-Id header is required");
        }

        if (StringUtils.hasText(storeHeader)) {
            UUID requestedStoreId;
            try {
                requestedStoreId = UUID.fromString(storeHeader.trim());
            } catch (IllegalArgumentException ex) {
                throw new BusinessValidationException("INVALID_STORE_ID", "X-Store-Id must be a valid UUID");
            }
            if (!principal.storeId().equals(requestedStoreId)) {
                throw new ForbiddenAccessException(
                    "STORE_ACCESS_DENIED",
                    "Caller is not authorized to access store " + requestedStoreId
                );
            }
        }

        StoreEntity store = storeRepository.findById(principal.storeId())
            .orElseThrow(() -> new UnauthorizedAccessException(
                "INVALID_STORE_SESSION",
                "Authenticated store account no longer exists"
            ));

        // Single-account-per-store model: actor identity and OWNER privilege come strictly from the persisted store record.
        return new StoreContext(
            store.getId(),
            store.getOwnerName(),
            StoreContext.ROLE_OWNER,
            "REST_API"
        );
    }

    private AuthenticatedStorePrincipal requireAuthenticatedPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
            || !authentication.isAuthenticated()
            || !(authentication.getPrincipal() instanceof AuthenticatedStorePrincipal principal)) {
            throw new UnauthorizedAccessException(
                "AUTHENTICATION_REQUIRED",
                "Authentication is required to access this resource"
            );
        }
        return principal;
    }
}
