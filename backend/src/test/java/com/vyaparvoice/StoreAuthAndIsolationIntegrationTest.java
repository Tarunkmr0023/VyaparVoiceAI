package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.common.HashUtil;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.SupportedLanguages;
import com.vyaparvoice.security.AuthProperties;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import com.vyaparvoice.udhaar.CustomerEntity;
import com.vyaparvoice.udhaar.CustomerRepository;
import com.vyaparvoice.voice.VoiceDraftService;
import com.vyaparvoice.voice.VoiceWsTicketEntity;
import com.vyaparvoice.voice.VoiceWsTicketRepository;
import com.vyaparvoice.voice.VoiceWsTicketService;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class StoreAuthAndIsolationIntegrationTest {

    private static final UUID DEMO_STORE_ID = AuthTestSupport.DEMO_STORE_ID;

    @LocalServerPort
    private int serverPort;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StoreRepository storeRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private VoiceWsTicketRepository ticketRepository;

    @Autowired
    private VoiceWsTicketService ticketService;

    @Autowired
    private VoiceDraftService voiceDraftService;

    @Autowired
    private AuthProperties authProperties;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private AuthenticationManager authenticationManager;

    @BeforeEach
    @AfterEach
    void cleanupTestStores() {
        TestDatabaseInitializer.assertIsolatedTestDatabase(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM voice_ws_tickets WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM activity_logs WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM ai_action_logs WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM voice_drafts WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM approval_requests WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM purchase_order_items WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM purchase_orders WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM udhaar_ledger_entries WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM sale_items WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM sales WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM customers WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM product_aliases WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM products WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM suppliers WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM stores WHERE id <> ?", DEMO_STORE_ID);
    }

    @Test
    void registrationLoginJwtValidationAndHeaderGuardsWorkEndToEnd() throws Exception {
        // 1. Unauthenticated protected endpoints fail cleanly with 401
        mockMvc.perform(get("/api/v1/auth/me"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"));

        mockMvc.perform(get("/api/v1/products")
                .header("X-Store-Id", DEMO_STORE_ID.toString())
                .header("X-Actor-Role", "OWNER"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"));

        // 2. Register Store A
        MvcResult registerRes = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "storeName": "Lakshmi Super Mart",
                      "ownerName": "Anita Sharma",
                      "email": "Anita@LakshmiMart.in",
                      "password": "StrongPass#2026",
                      "preferredLanguage": "hinglish"
                    }
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.store.name").value("Lakshmi Super Mart"))
            .andExpect(jsonPath("$.store.ownerName").value("Anita Sharma"))
            .andExpect(jsonPath("$.store.loginEmail").value("anita@lakshmimart.in"))
            .andReturn();

        String regBody = registerRes.getResponse().getContentAsString();
        assertThat(regBody).doesNotContain("passwordHash").doesNotContain("StrongPass#2026");

        JsonNode regJson = objectMapper.readTree(regBody);
        UUID storeAId = UUID.fromString(regJson.get("store").get("id").asText());
        String tokenA = regJson.get("accessToken").asText();

        // 3. Stored password in DB is BCrypt-hashed, never plaintext
        StoreEntity storeA = storeRepository.findById(storeAId).orElseThrow();
        assertThat(storeA.getLoginEmail()).isEqualTo("anita@lakshmimart.in");
        assertThat(storeA.getPasswordHash()).startsWith("$2");
        assertThat(storeA.getPasswordHash()).doesNotContain("StrongPass#2026");

        // 4. Duplicate email (case-insensitive) rejected with 409 EMAIL_ALREADY_REGISTERED
        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "storeName": "Duplicate Mart",
                      "ownerName": "Someone Else",
                      "email": "ANITA@lakshmimart.in",
                      "password": "AnotherPassword#1"
                    }
                    """))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("EMAIL_ALREADY_REGISTERED"));

        // 5. Invalid password and unknown email return generic 401 INVALID_CREDENTIALS
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"anita@lakshmimart.in\", \"password\": \"WrongPassword#1\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"));

        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"unknown@store.in\", \"password\": \"StrongPass#2026\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"));

        // 6. Valid login returns JWT and store details
        MvcResult loginRes = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"  ANITA@LakshmiMart.in  \", \"password\": \"StrongPass#2026\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.store.id").value(storeAId.toString()))
            .andReturn();
        String loginToken = objectMapper.readTree(loginRes.getResponse().getContentAsString()).get("accessToken").asText();

        // 7. /auth/me with matching X-Store-Id works; mismatched X-Store-Id rejected with 403 STORE_ACCESS_DENIED
        mockMvc.perform(get("/api/v1/auth/me")
                .header("Authorization", "Bearer " + loginToken)
                .header("X-Store-Id", storeAId.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(storeAId.toString()))
            .andExpect(jsonPath("$.ownerName").value("Anita Sharma"));

        mockMvc.perform(get("/api/v1/products")
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Store-Id", DEMO_STORE_ID.toString()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("STORE_ACCESS_DENIED"));

        // 8. Missing X-Store-Id on business endpoint is rejected cleanly
        mockMvc.perform(get("/api/v1/products")
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("MISSING_STORE_ID"));

        // 9. Invalid signature & expired JWT return 401 INVALID_TOKEN
        String tamperedToken = tokenA.substring(0, tokenA.length() - 4) + "AAAA";
        mockMvc.perform(get("/api/v1/auth/me")
                .header("Authorization", "Bearer " + tamperedToken))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("INVALID_TOKEN"));

        String expiredToken = createSignedJwt(storeAId, storeA.getLoginEmail(), Instant.now().minusSeconds(300));
        mockMvc.perform(get("/api/v1/auth/me")
                .header("Authorization", "Bearer " + expiredToken))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("TOKEN_EXPIRED"));
    }

    @Test
    void twoRegisteredStoresAreCompletelyIsolatedAcrossAllModulesAndIgnoreSpoofedActorHeaders() throws Exception {
        JsonNode storeAReg = registerStore("Shakti Kirana", "Ramesh Patel", "ramesh@shakti.in", "ShaktiPass#123");
        JsonNode storeBReg = registerStore("Nirmala Store", "Nirmala Devi", "nirmala@nirmalastore.in", "NirmalaPass#123");

        String storeAId = storeAReg.get("store").get("id").asText();
        String tokenA = storeAReg.get("accessToken").asText();
        String storeBId = storeBReg.get("store").get("id").asText();
        String tokenB = storeBReg.get("accessToken").asText();

        // Both stores create overlapping product SKU/name & customer name
        MvcResult prodARes = mockMvc.perform(post("/api/v1/products")
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Store-Id", storeAId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"sku": "SHARED-01", "name": "Taj Tea 250g", "unitLabel": "pack", "unitPriceInr": 120.00, "stockQty": 15, "reorderLevel": 3}
                    """))
            .andExpect(status().isCreated())
            .andReturn();
        String prodAId = objectMapper.readTree(prodARes.getResponse().getContentAsString()).get("id").asText();

        MvcResult prodBRes = mockMvc.perform(post("/api/v1/products")
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Store-Id", storeBId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"sku": "SHARED-01", "name": "Taj Tea 250g", "unitLabel": "pack", "unitPriceInr": 135.00, "stockQty": 9, "reorderLevel": 2}
                    """))
            .andExpect(status().isCreated())
            .andReturn();
        String prodBId = objectMapper.readTree(prodBRes.getResponse().getContentAsString()).get("id").asText();

        CustomerEntity custA = new CustomerEntity();
        custA.setStoreId(UUID.fromString(storeAId));
        custA.setName("Kiran Sharma");
        custA.setCreditLimitInr(new BigDecimal("2000.00"));
        String custAId = customerRepository.saveAndFlush(custA).getId().toString();

        CustomerEntity custB = new CustomerEntity();
        custB.setStoreId(UUID.fromString(storeBId));
        custB.setName("Kiran Sharma");
        custB.setCreditLimitInr(new BigDecimal("5000.00"));
        String custBId = customerRepository.saveAndFlush(custB).getId().toString();

        // Store A creates a sale with spoofed X-Actor-Name / X-Actor-Role headers
        MvcResult saleARes = mockMvc.perform(post("/api/v1/sales")
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Store-Id", storeAId)
                .header("X-Actor-Name", "Spoofed Intruder")
                .header("X-Actor-Role", "STAFF")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"customerId": "%s", "paymentMode": "UDHAAR", "source": "POS", "items": [{"productId": "%s", "quantity": 2}]}
                    """.formatted(custAId, prodAId)))
            .andExpect(status().isCreated())
            .andReturn();
        String saleAId = objectMapper.readTree(saleARes.getResponse().getContentAsString()).get("id").asText();

        // Verify activity audit stored authenticated DB ownerName, NOT spoofed X-Actor-Name
        List<String> actorsA = jdbcTemplate.queryForList(
            "SELECT DISTINCT actor FROM activity_logs WHERE store_id = ?",
            String.class,
            UUID.fromString(storeAId)
        );
        assertThat(actorsA).containsOnly("Ramesh Patel");
        assertThat(actorsA).doesNotContain("Spoofed Intruder");

        // Store B cannot read Store A's product, customer, sale, or cancel Store A's sale
        mockMvc.perform(get("/api/v1/products/{id}", prodAId)
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Store-Id", storeBId))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/customers/{id}/balance", custAId)
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Store-Id", storeBId))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/sales/{id}/cancel", saleAId)
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Store-Id", storeBId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Cross-store cancel attempt\"}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("SALE_NOT_FOUND"));

        // Store B's sales summary remains zero while Store A's summary reflects 240.00
        mockMvc.perform(get("/api/v1/sales/summary")
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Store-Id", storeBId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.completedSalesCount").value(0))
            .andExpect(jsonPath("$.completedSalesTotalInr").value(0.0));

        // Store A owner can cancel Store A's own sale even if spoofed X-Actor-Role: STAFF is sent
        mockMvc.perform(post("/api/v1/sales/{id}/cancel", saleAId)
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Store-Id", storeAId)
                .header("X-Actor-Role", "STAFF")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Verified owner cancellation\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sale.status").value("CANCELLED"));

        // Store A creates a voice draft; Store B cannot access or confirm it
        StoreContext storeACtx = new StoreContext(UUID.fromString(storeAId), "Ramesh Patel", "OWNER", "VOICE_WS");
        var draftA = voiceDraftService.saveDraft(
            storeACtx,
            null,
            "SALE",
            "hinglish",
            "2 taj tea kiran ko",
            Map.of("productId", prodAId, "quantity", 2),
            List.of(),
            "READY"
        );
        mockMvc.perform(get("/api/v1/voice/drafts/pending")
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Store-Id", storeBId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isEmpty());

        mockMvc.perform(post("/api/v1/voice/drafts/{id}/confirm-result", draftA.getId())
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Store-Id", storeBId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"CONFIRMED\", \"summary\": \"Cross-store hijack attempt\"}"))
            .andExpect(status().isNotFound());

        // Cross-store reference in sale/payment body (Store A using Store B customer/product) is rejected
        mockMvc.perform(post("/api/v1/sales")
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Store-Id", storeAId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"customerId": "%s", "paymentMode": "UDHAAR", "items": [{"productId": "%s", "quantity": 1}]}
                    """.formatted(custBId, prodAId)))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/sales")
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Store-Id", storeAId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"paymentMode": "CASH", "items": [{"productId": "%s", "quantity": 1}]}
                    """.formatted(prodBId)))
            .andExpect(status().isNotFound());
    }

    @Test
    void voiceWebSocketTicketLifecycleSingleUseExpiryAndLogoutRevocation() throws Exception {
        JsonNode storeReg = registerStore("Ganesh Provision", "Ganesh Rao", "ganesh@provision.in", "GaneshPass#123");
        String storeId = storeReg.get("store").get("id").asText();
        String token = storeReg.get("accessToken").asText();

        // 1. Issue WS ticket and verify hash stored in DB (not plaintext)
        MvcResult ticketRes1 = mockMvc.perform(post("/api/v1/auth/ws-ticket")
                .header("Authorization", "Bearer " + token)
                .header("X-Store-Id", storeId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ticket").isNotEmpty())
            .andExpect(jsonPath("$.expiresInSeconds").value(30))
            .andExpect(jsonPath("$.storeId").value(storeId))
            .andReturn();

        String rawTicket1 = objectMapper.readTree(ticketRes1.getResponse().getContentAsString()).get("ticket").asText();
        VoiceWsTicketEntity savedTicket1 = ticketRepository.findByTicketHash(HashUtil.sha256(rawTicket1)).orElseThrow();
        assertThat(savedTicket1.getTicketHash()).isNotEqualTo(rawTicket1);
        assertThat(savedTicket1.getConsumedAt()).isNull();

        // 2. Unauthenticated WebSocket connection is rejected during upgrade
        StandardWebSocketClient wsClient = new StandardWebSocketClient();
        assertThatThrownBy(() -> wsClient.execute(
            new TextWebSocketHandler(),
            new WebSocketHttpHeaders(),
            URI.create("ws://localhost:" + serverPort + "/api/v1/voice/live")
        ).get(5, TimeUnit.SECONDS)).isInstanceOf(Exception.class);

        // 3. Valid single-use ticket connects cleanly
        WebSocketSession liveSession = wsClient.execute(
            new TextWebSocketHandler(),
            new WebSocketHttpHeaders(),
            URI.create("ws://localhost:" + serverPort + "/api/v1/voice/live?ticket=" + rawTicket1)
        ).get(5, TimeUnit.SECONDS);
        assertThat(liveSession.isOpen()).isTrue();
        VoiceWsTicketEntity consumedTicket1 = ticketRepository.findByTicketHash(HashUtil.sha256(rawTicket1)).orElseThrow();
        assertThat(consumedTicket1.getConsumedAt()).isNotNull();
        assertThat(consumedTicket1.getStoreId()).isEqualTo(UUID.fromString(storeId));

        // 4. Replaying the same ticket is rejected (single-use)
        assertThatThrownBy(() -> wsClient.execute(
            new TextWebSocketHandler(),
            new WebSocketHttpHeaders(),
            URI.create("ws://localhost:" + serverPort + "/api/v1/voice/live?ticket=" + rawTicket1)
        ).get(5, TimeUnit.SECONDS)).isInstanceOf(Exception.class);

        // 5. Expired ticket is rejected
        MvcResult expiredRes = mockMvc.perform(post("/api/v1/auth/ws-ticket")
                .header("Authorization", "Bearer " + token)
                .header("X-Store-Id", storeId))
            .andExpect(status().isOk())
            .andReturn();
        String expiredRawTicket = objectMapper.readTree(expiredRes.getResponse().getContentAsString()).get("ticket").asText();
        jdbcTemplate.update(
            "UPDATE voice_ws_tickets SET expires_at = ? WHERE ticket_hash = ?",
            java.sql.Timestamp.from(Instant.now().minusSeconds(60)),
            HashUtil.sha256(expiredRawTicket)
        );
        assertThatThrownBy(() -> ticketService.consumeTicket(expiredRawTicket))
            .isInstanceOf(com.vyaparvoice.common.UnauthorizedAccessException.class);

        // 6. Logout revokes unused active WS tickets AND terminates open live WS session
        MvcResult revokeCandidateRes = mockMvc.perform(post("/api/v1/auth/ws-ticket")
                .header("Authorization", "Bearer " + token)
                .header("X-Store-Id", storeId))
            .andExpect(status().isOk())
            .andReturn();
        String revokeCandidateRaw = objectMapper.readTree(revokeCandidateRes.getResponse().getContentAsString())
            .get("ticket").asText();

        mockMvc.perform(post("/api/v1/auth/logout")
                .header("Authorization", "Bearer " + token)
                .header("X-Store-Id", storeId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.loggedOut").value(true));

        assertThatThrownBy(() -> ticketService.consumeTicket(revokeCandidateRaw))
            .isInstanceOf(com.vyaparvoice.common.UnauthorizedAccessException.class);

        // Poll briefly for async WebSocket close frame propagation
        long deadline = System.currentTimeMillis() + 3000;
        while (liveSession.isOpen() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        if (liveSession.isOpen()) {
            liveSession.close(CloseStatus.NORMAL);
            throw new AssertionError("Expected active WebSocket session to be closed on logout");
        }
    }

    @Test
    void nonTestStartupFailsWhenJwtSecretIsMissingOrInsecure() {
        assertThatThrownBy(() ->
            new SpringApplicationBuilder(VyaparVoiceApplication.class)
                .web(WebApplicationType.SERVLET)
                .run(
                    "--server.port=0",
                    "--vyaparvoice.auth.allow-test-secret=false",
                    "--vyaparvoice.auth.jwt-secret=short-insecure-secret",
                    "--spring.flyway.enabled=false"
                )
        ).hasStackTraceContaining("JWT_SECRET");
    }

    private JsonNode registerStore(String storeName, String ownerName, String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "storeName": "%s",
                      "ownerName": "%s",
                      "email": "%s",
                      "password": "%s",
                      "preferredLanguage": "hinglish"
                    }
                    """.formatted(storeName, ownerName, email, password)))
            .andExpect(status().isCreated())
            .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private String createSignedJwt(UUID storeId, String email, Instant expiresAt) throws Exception {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString(
            objectMapper.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT"))
        );
        String payload = encoder.encodeToString(objectMapper.writeValueAsBytes(Map.of(
            "iss", authProperties.getJwtIssuer(),
            "aud", authProperties.getJwtAudience(),
            "sub", storeId.toString(),
            "email", email,
            "iat", expiresAt.minusSeconds(60).getEpochSecond(),
            "exp", expiresAt.getEpochSecond(),
            "jti", UUID.randomUUID().toString()
        )));
        String signingInput = header + "." + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(authProperties.getJwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = encoder.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        return signingInput + "." + sig;
    }

    @Test
    void supportedLanguagesEndpointIsPublicMatchesBackendRegistryAndValidationRejectsUnsupportedLanguages() throws Exception {
        MvcResult langRes = mockMvc.perform(get("/api/v1/auth/languages"))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode langArray = objectMapper.readTree(langRes.getResponse().getContentAsString());
        assertThat(langArray.isArray()).isTrue();
        assertThat(langArray.size()).isEqualTo(SupportedLanguages.options().size());
        List<String> returnedCodes = new java.util.ArrayList<>();
        langArray.forEach(node -> returnedCodes.add(node.get("code").asText()));
        assertThat(returnedCodes).containsExactlyElementsOf(
            SupportedLanguages.options().stream().map(SupportedLanguages.LanguageOption::code).toList()
        );

        String email = "punjabi-store-" + UUID.randomUUID().toString().substring(0, 8) + "@example.in";
        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "storeName": "Khalsa Kirana",
                      "ownerName": "Gurpreet Singh",
                      "email": "%s",
                      "password": "StrongPassword#1",
                      "preferredLanguage": "pa"
                    }
                    """.formatted(email)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.store.preferredLanguage").value("pa"));

        String badEmail = "badlang-" + UUID.randomUUID().toString().substring(0, 8) + "@example.in";
        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "storeName": "Bad Lang Kirana",
                      "ownerName": "Test",
                      "email": "%s",
                      "password": "StrongPassword#1",
                      "preferredLanguage": "xx"
                    }
                    """.formatted(badEmail)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_LANGUAGE"));
    }

    @Test
    void defaultInMemoryUserDetailsServiceIsDisabledWhileStatelessAuthenticationManagerBacksOffAutoConfig() {
        assertThat(applicationContext.getBeansOfType(UserDetailsService.class)).isEmpty();
        assertThatThrownBy(() -> authenticationManager.authenticate(
            new UsernamePasswordAuthenticationToken("user", "password")
        )).isInstanceOf(AuthenticationServiceException.class);
    }
}
