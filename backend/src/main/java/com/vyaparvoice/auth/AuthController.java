package com.vyaparvoice.auth;

import com.vyaparvoice.auth.AuthDtos.AuthResponse;
import com.vyaparvoice.auth.AuthDtos.LoginRequest;
import com.vyaparvoice.auth.AuthDtos.LogoutResponse;
import com.vyaparvoice.auth.AuthDtos.RegisterStoreRequest;
import com.vyaparvoice.auth.AuthDtos.WsTicketResponse;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.StoreContextResolver;
import com.vyaparvoice.common.SupportedLanguages;
import com.vyaparvoice.common.SupportedLanguages.LanguageOption;
import com.vyaparvoice.store.StoreDtos.StoreResponse;
import com.vyaparvoice.voice.VoiceWsTicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication", description = "Store registration, login, session profile, and WebSocket ticket issuance")
public class AuthController {

    private final AuthService authService;
    private final VoiceWsTicketService voiceWsTicketService;
    private final StoreContextResolver storeContextResolver;

    public AuthController(
        AuthService authService,
        VoiceWsTicketService voiceWsTicketService,
        StoreContextResolver storeContextResolver
    ) {
        this.authService = authService;
        this.voiceWsTicketService = voiceWsTicketService;
        this.storeContextResolver = storeContextResolver;
    }

    @GetMapping("/languages")
    @Operation(summary = "List all supported store and Gemini Live voice languages")
    public List<LanguageOption> supportedLanguages() {
        return SupportedLanguages.options();
    }

    @PostMapping("/register")
    @Operation(summary = "Register a new store account and issue an authenticated JWT")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterStoreRequest body) {
        AuthResponse response = authService.register(body);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/login")
    @Operation(summary = "Authenticate a store account by email and password")
    public AuthResponse login(HttpServletRequest request, @Valid @RequestBody LoginRequest body) {
        return authService.login(body, request.getRemoteAddr());
    }

    @GetMapping("/me")
    @Operation(summary = "Return the authenticated store profile excluding credentials")
    public StoreResponse me(HttpServletRequest request) {
        StoreContext ctx = storeContextResolver.resolveOptionalStoreHeader(request);
        return authService.getAuthenticatedStore(ctx);
    }

    @PostMapping("/logout")
    @Operation(summary = "Revoke active WebSocket tickets and clear active voice sessions for this store")
    public LogoutResponse logout(HttpServletRequest request) {
        StoreContext ctx = storeContextResolver.resolveOptionalStoreHeader(request);
        return authService.logout(ctx);
    }

    @PostMapping("/ws-ticket")
    @Operation(summary = "Issue a short-lived, single-use WebSocket authentication ticket bound to the authenticated store")
    public WsTicketResponse issueVoiceWsTicket(HttpServletRequest request) {
        StoreContext ctx = storeContextResolver.resolveOptionalStoreHeader(request);
        return voiceWsTicketService.issueTicket(ctx);
    }
}
