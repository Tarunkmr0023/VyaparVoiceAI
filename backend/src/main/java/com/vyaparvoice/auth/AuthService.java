package com.vyaparvoice.auth;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.auth.AuthDtos.AuthResponse;
import com.vyaparvoice.auth.AuthDtos.LoginRequest;
import com.vyaparvoice.auth.AuthDtos.LogoutResponse;
import com.vyaparvoice.auth.AuthDtos.RegisterStoreRequest;
import com.vyaparvoice.common.BusinessConflictException;
import com.vyaparvoice.common.BusinessValidationException;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.UnauthorizedAccessException;
import com.vyaparvoice.security.JwtTokenService;
import com.vyaparvoice.security.JwtTokenService.IssuedToken;
import com.vyaparvoice.security.LoginRateLimiter;
import com.vyaparvoice.store.StoreDtos.StoreResponse;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import com.vyaparvoice.voice.VoiceSessionManager;
import com.vyaparvoice.voice.VoiceWsTicketService;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class AuthService {

    private static final Set<String> SUPPORTED_LANGUAGES = Set.of("hi", "hinglish", "en");
    private static final Set<String> SUPPORTED_PO_POLICIES = Set.of("CONFIRM_WITHIN_LIMIT", "REQUIRE_APPROVAL");
    // Pre-computed dummy BCrypt hash so unknown email attempts still perform comparable hashing work.
    private static final String DUMMY_BCRYPT_HASH =
        "$2a$12$R9h/cIPz0gi.URNNX3kh2OPST9/PgBkqquzi.Ss7KIUgO2t0jWMUW";

    private final StoreRepository storeRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final LoginRateLimiter loginRateLimiter;
    private final VoiceWsTicketService voiceWsTicketService;
    private final VoiceSessionManager voiceSessionManager;
    private final ActivityService activityService;

    public AuthService(
        StoreRepository storeRepository,
        PasswordEncoder passwordEncoder,
        JwtTokenService jwtTokenService,
        LoginRateLimiter loginRateLimiter,
        VoiceWsTicketService voiceWsTicketService,
        VoiceSessionManager voiceSessionManager,
        ActivityService activityService
    ) {
        this.storeRepository = storeRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
        this.loginRateLimiter = loginRateLimiter;
        this.voiceWsTicketService = voiceWsTicketService;
        this.voiceSessionManager = voiceSessionManager;
        this.activityService = activityService;
    }

    @Transactional
    public AuthResponse register(RegisterStoreRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        if (storeRepository.existsByLoginEmailIgnoreCase(normalizedEmail)) {
            throw new BusinessConflictException(
                "EMAIL_ALREADY_REGISTERED",
                "A store account with this login email already exists"
            );
        }

        String language = StringUtils.hasText(request.preferredLanguage())
            ? request.preferredLanguage().trim().toLowerCase(Locale.ROOT)
            : "hinglish";
        if (!SUPPORTED_LANGUAGES.contains(language)) {
            throw new BusinessValidationException(
                "INVALID_LANGUAGE",
                "preferredLanguage must be one of: hi, hinglish, en"
            );
        }

        String poPolicy = StringUtils.hasText(request.poConfirmationPolicy())
            ? request.poConfirmationPolicy().trim().toUpperCase(Locale.ROOT)
            : "CONFIRM_WITHIN_LIMIT";
        if (!SUPPORTED_PO_POLICIES.contains(poPolicy)) {
            throw new BusinessValidationException(
                "INVALID_PO_POLICY",
                "poConfirmationPolicy must be CONFIRM_WITHIN_LIMIT or REQUIRE_APPROVAL"
            );
        }

        StoreEntity store = new StoreEntity();
        store.setName(request.storeName().trim());
        store.setOwnerName(request.ownerName().trim());
        store.setLoginEmail(normalizedEmail);
        store.setPasswordHash(passwordEncoder.encode(request.password()));
        store.setPreferredLanguage(language);
        store.setPoApprovalLimitInr(
            request.poApprovalLimitInr() != null ? request.poApprovalLimitInr() : new BigDecimal("10000.00")
        );
        store.setDefaultCreditLimitInr(
            request.defaultCreditLimitInr() != null ? request.defaultCreditLimitInr() : new BigDecimal("3500.00")
        );
        store.setPoConfirmationPolicy(poPolicy);

        StoreEntity saved = storeRepository.saveAndFlush(store);
        StoreContext ctx = new StoreContext(saved.getId(), saved.getOwnerName(), StoreContext.ROLE_OWNER, "AUTH_REGISTER");
        activityService.recordSuccess(
            ctx,
            "STORE_REGISTERED",
            "STORE",
            saved.getId(),
            "Registered new store account " + saved.getName()
        );

        IssuedToken issued = jwtTokenService.issueToken(saved);
        return new AuthResponse(
            issued.token(),
            "Bearer",
            issued.expiresInSeconds(),
            issued.expiresAt(),
            StoreResponse.from(saved)
        );
    }

    @Transactional
    public AuthResponse login(LoginRequest request, String clientIp) {
        String normalizedEmail = normalizeEmail(request.email());
        String rateKey = normalizedEmail + "|" + (StringUtils.hasText(clientIp) ? clientIp : "unknown");
        loginRateLimiter.checkAllowed(rateKey);

        Optional<StoreEntity> storeOpt = storeRepository.findByLoginEmailIgnoreCase(normalizedEmail);
        if (storeOpt.isEmpty() || !StringUtils.hasText(storeOpt.get().getPasswordHash())) {
            passwordEncoder.matches(request.password(), DUMMY_BCRYPT_HASH);
            loginRateLimiter.recordFailure(rateKey);
            throw new UnauthorizedAccessException("INVALID_CREDENTIALS", "Invalid email or password");
        }

        StoreEntity store = storeOpt.get();
        if (!passwordEncoder.matches(request.password(), store.getPasswordHash())) {
            loginRateLimiter.recordFailure(rateKey);
            throw new UnauthorizedAccessException("INVALID_CREDENTIALS", "Invalid email or password");
        }

        loginRateLimiter.reset(rateKey);
        StoreContext ctx = new StoreContext(store.getId(), store.getOwnerName(), StoreContext.ROLE_OWNER, "AUTH_LOGIN");
        activityService.recordSuccess(
            ctx,
            "STORE_LOGIN",
            "STORE",
            store.getId(),
            "Authenticated store session for " + store.getName()
        );

        IssuedToken issued = jwtTokenService.issueToken(store);
        return new AuthResponse(
            issued.token(),
            "Bearer",
            issued.expiresInSeconds(),
            issued.expiresAt(),
            StoreResponse.from(store)
        );
    }

    @Transactional(readOnly = true)
    public StoreResponse getAuthenticatedStore(StoreContext ctx) {
        StoreEntity store = storeRepository.findById(ctx.storeId())
            .orElseThrow(() -> new UnauthorizedAccessException("INVALID_STORE_SESSION", "Store session is no longer valid"));
        return StoreResponse.from(store);
    }

    @Transactional
    public LogoutResponse logout(StoreContext ctx) {
        voiceWsTicketService.revokeActiveTicketsForStore(ctx.storeId());
        voiceSessionManager.terminateSessionsForStore(ctx.storeId(), "Store logged out");
        activityService.recordSuccess(
            ctx,
            "STORE_LOGOUT",
            "STORE",
            ctx.storeId(),
            "Logged out store session for " + ctx.actorName()
        );
        return new LogoutResponse(
            true,
            "Client session cleared and active voice WebSocket tickets revoked. Existing stateless JWT expires naturally at its expiry timestamp."
        );
    }

    private String normalizeEmail(String rawEmail) {
        if (!StringUtils.hasText(rawEmail)) {
            throw new BusinessValidationException("INVALID_EMAIL", "Email is required");
        }
        return rawEmail.trim().toLowerCase(Locale.ROOT);
    }
}
