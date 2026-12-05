package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vyaparvoice.auth.AuthDtos.WsTicketResponse;
import com.vyaparvoice.common.AppCorsProperties;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.security.JwtTokenService;
import com.vyaparvoice.store.StoreRepository;
import com.vyaparvoice.voice.VoiceWsTicketService;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.cors.allowed-origins=http://localhost:5173,https://shop.vyaparvoice.example")
class CorsAndOriginIntegrationTest {

    private static final UUID DEMO_STORE_ID = AuthTestSupport.DEMO_STORE_ID;

    @LocalServerPort
    private int serverPort;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AppCorsProperties corsProperties;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private StoreRepository storeRepository;

    @Autowired
    private VoiceWsTicketService ticketService;

    @Test
    void corsPropertiesDefaultLocalOriginAndRejectWildcardWithCredentials() {
        AppCorsProperties defaults = new AppCorsProperties();
        assertThat(defaults.normalizedAllowedOrigins()).containsExactly("http://localhost:5173");
        assertThat(defaults.isAllowCredentials()).isTrue();
        assertThat(defaults.getMaxAgeSeconds()).isEqualTo(3600L);
        assertThat(defaults.normalizedExposedHeaders()).containsExactly("X-Correlation-Id");

        AppCorsProperties wildcardWithCreds = new AppCorsProperties();
        wildcardWithCreds.setAllowedOrigins(List.of("*"));
        wildcardWithCreds.setAllowCredentials(true);
        assertThatThrownBy(wildcardWithCreds::validateConfiguration)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Wildcard");
    }

    @Test
    void restCorsAllowsDefaultAndConfiguredOriginsEnforcesHeadersAndRejectsUntrustedOrigin() throws Exception {
        // 1. Default local origin preflight succeeds with credentials, methods, allowed headers, and max-age
        mockMvc.perform(options("/api/v1/products")
                .header("Origin", "http://localhost:5173")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Authorization,X-Store-Id,Idempotency-Key,Content-Type"))
            .andExpect(status().isOk())
            .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
            .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
            .andExpect(header().string("Access-Control-Max-Age", "3600"));

        // 2. Configured additional origin works for actual authenticated REST request and exposes X-Correlation-Id
        mockMvc.perform(get("/api/v1/auth/me")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .header("Origin", "https://shop.vyaparvoice.example"))
            .andExpect(status().isOk())
            .andExpect(header().string("Access-Control-Allow-Origin", "https://shop.vyaparvoice.example"))
            .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
            .andExpect(header().string("Access-Control-Expose-Headers", "X-Correlation-Id"));

        // 3. Disallowed request header rejected on preflight
        mockMvc.perform(options("/api/v1/products")
                .header("Origin", "http://localhost:5173")
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "X-Disallowed-Header"))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        // 4. Unconfigured origin rejected
        mockMvc.perform(options("/api/v1/products")
                .header("Origin", "https://untrusted.example")
                .header("Access-Control-Request-Method", "GET"))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        assertThat(corsProperties.normalizedAllowedOrigins())
            .containsExactly("http://localhost:5173", "https://shop.vyaparvoice.example");
    }

    @Test
    void webSocketOriginValidationUsesSameCorsConfiguration() throws Exception {
        StandardWebSocketClient wsClient = new StandardWebSocketClient();
        StoreContext ctx = new StoreContext(DEMO_STORE_ID, "Rajesh Gupta", StoreContext.ROLE_OWNER, "REST_API");

        // 1. Default local origin connects cleanly with single-use ticket
        WsTicketResponse localTicket = ticketService.issueTicket(ctx);
        WebSocketHttpHeaders localHeaders = new WebSocketHttpHeaders();
        localHeaders.setOrigin("http://localhost:5173");
        WebSocketSession localSession = wsClient.execute(
            new TextWebSocketHandler(),
            localHeaders,
            URI.create("ws://localhost:" + serverPort + "/api/v1/voice/live?ticket=" + localTicket.ticket())
        ).get(5, TimeUnit.SECONDS);
        assertThat(localSession.isOpen()).isTrue();
        localSession.close(CloseStatus.NORMAL);

        // 2. Configured additional origin connects cleanly
        WsTicketResponse extraTicket = ticketService.issueTicket(ctx);
        WebSocketHttpHeaders extraHeaders = new WebSocketHttpHeaders();
        extraHeaders.setOrigin("https://shop.vyaparvoice.example");
        WebSocketSession extraSession = wsClient.execute(
            new TextWebSocketHandler(),
            extraHeaders,
            URI.create("ws://localhost:" + serverPort + "/api/v1/voice/live?ticket=" + extraTicket.ticket())
        ).get(5, TimeUnit.SECONDS);
        assertThat(extraSession.isOpen()).isTrue();
        extraSession.close(CloseStatus.NORMAL);

        // 3. Unconfigured origin is rejected even with an unused valid ticket
        WsTicketResponse untrustedTicket = ticketService.issueTicket(ctx);
        WebSocketHttpHeaders evilHeaders = new WebSocketHttpHeaders();
        evilHeaders.setOrigin("https://untrusted.example");
        assertThatThrownBy(() -> wsClient.execute(
            new TextWebSocketHandler(),
            evilHeaders,
            URI.create("ws://localhost:" + serverPort + "/api/v1/voice/live?ticket=" + untrustedTicket.ticket())
        ).get(5, TimeUnit.SECONDS)).isInstanceOf(Exception.class);
    }
}
