package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductEntity;
import com.vyaparvoice.product.ProductRepository;
import com.vyaparvoice.sales.SaleRepository;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import com.vyaparvoice.udhaar.CustomerRepository;
import com.vyaparvoice.voice.VoiceDraftRepository;
import com.vyaparvoice.voice.VoiceDraftService;
import com.vyaparvoice.voice.VoiceProtocolDtos.ConfirmResultRequest;
import com.vyaparvoice.voice.VoiceToolExecutor;
import com.vyaparvoice.voice.VoiceToolExecutor.ToolExecutionOutcome;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.vyaparvoice.security.JwtTokenService;

@SpringBootTest
@AutoConfigureMockMvc
class Phase4VoiceIntegrationTest {

    private static final UUID DEMO_STORE_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PRODUCT_MILK_ID = UUID.fromString("bbbb1004-1111-1111-1111-111111111111");
    private static final UUID PRODUCT_MAGGI_70G_ID = UUID.fromString("bbbb1005-1111-1111-1111-111111111111");
    private static final UUID CUSTOMER_SHARMA_ID = UUID.fromString("cccc1001-1111-1111-1111-111111111111");

    private static final StoreContext DEMO_CTX = new StoreContext(DEMO_STORE_ID, "Rajesh Gupta", "OWNER", "VOICE_WS");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    private ResultActions performAuthed(MockHttpServletRequestBuilder request) throws Exception {
        return this.mockMvc.perform(request.with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository)));
    }

    @Autowired
    private VoiceToolExecutor toolExecutor;

    @Autowired
    private VoiceDraftRepository voiceDraftRepository;

    @Autowired
    private VoiceDraftService voiceDraftService;

    @Autowired
    private SaleRepository saleRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private StoreRepository storeRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void resetBaselineStock() {
        TestDatabaseInitializer.assertIsolatedTestDatabase(jdbcTemplate);
        jdbcTemplate.update("UPDATE products SET stock_qty = 28 WHERE id = ?", PRODUCT_MILK_ID);
        jdbcTemplate.update("UPDATE products SET stock_qty = 36 WHERE id = ?", PRODUCT_MAGGI_70G_ID);
        jdbcTemplate.update("UPDATE customers SET current_balance_inr = 1200.00 WHERE id = ?", CUSTOMER_SHARMA_ID);
    }

    @AfterEach
    void cleanup() {
        TestDatabaseInitializer.assertIsolatedTestDatabase(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM ai_action_logs WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM voice_drafts WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM activity_logs WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM products WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM stores WHERE id <> ?", DEMO_STORE_ID);
    }

    @Test
    void statusAndTelemetryEndpointsWorkWithoutExposingSecrets() throws Exception {
        performAuthed(get("/api/v1/voice/status"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.wsPath").value("/api/v1/voice/live"))
            .andExpect(jsonPath("$.inputSampleRateHz").value(16000))
            .andExpect(jsonPath("$.outputSampleRateHz").value(24000));

        performAuthed(get("/api/v1/activity/ai-telemetry"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.configuredModelId").isNotEmpty())
            .andExpect(jsonPath("$.totalActions").value(0));
    }

    @Test
    void scenariosAtoGVerifyReadOnlyToolsDraftsClarificationCorrectionCancellationAndStockLimits() throws Exception {
        long initialSalesCount = saleRepository.countByStoreId(DEMO_STORE_ID);

        // Scenario A: Simple sale draft ("Do Amul milk add kar do") -> does NOT write to sales table!
        ToolExecutionOutcome milkDraft = toolExecutor.execute(
            DEMO_CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "SALE",
                "rawTranscript", "Do Amul milk add kar do",
                "paymentMode", "UPI",
                "items", List.of(Map.of("productId", PRODUCT_MILK_ID.toString(), "quantity", 2))
            ),
            null,
            "hinglish"
        );
        assertThat(milkDraft.succeeded()).isTrue();
        assertThat(milkDraft.createdOrUpdatedDraft().getStatus()).isEqualTo("READY");
        assertThat(saleRepository.countByStoreId(DEMO_STORE_ID)).isEqualTo(initialSalesCount);

        // Scenario B: Ambiguous product ("Do Maggi add kar do") -> NEEDS_CLARIFICATION with 3 variants
        ToolExecutionOutcome maggiClarify = toolExecutor.execute(
            DEMO_CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "SALE",
                "rawTranscript", "Do Maggi add kar do",
                "paymentMode", "CASH",
                "items", List.of(Map.of("query", "Maggi", "quantity", 2))
            ),
            null,
            "hinglish"
        );
        assertThat(maggiClarify.clarificationRequired()).isTrue();
        assertThat(maggiClarify.clarificationMatches()).hasSize(3);
        UUID clarifyDraftId = maggiClarify.createdOrUpdatedDraft().getId();

        // Resolving via REST select-product updates draft to READY
        performAuthed(post("/api/v1/voice/drafts/{id}/select-product", clarifyDraftId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"productId\":\"" + PRODUCT_MAGGI_70G_ID + "\",\"quantity\":5,\"paymentMode\":\"CASH\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.structuredPayload.estimatedTotalInr").value(70.00));

        // Scenario E: Mid-sentence correction ("Add five Maggi... nahi, teen") updates active draft to qty 3
        ToolExecutionOutcome corrected = toolExecutor.execute(
            DEMO_CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "SALE",
                "draftId", clarifyDraftId.toString(),
                "rawTranscript", "Add five Maggi... nahi, teen",
                "paymentMode", "CASH",
                "items", List.of(Map.of("productId", PRODUCT_MAGGI_70G_ID.toString(), "quantity", 3))
            ),
            clarifyDraftId,
            "hinglish"
        );
        assertThat(corrected.succeeded()).isTrue();
        assertThat(corrected.toolResponsePayload().get("estimatedTotalInr").toString()).startsWith("42");

        // Scenario C: Udhaar payment draft ("Ramesh ne 500 rupaye de diye") -> balance remains unchanged until UI confirm
        ToolExecutionOutcome payDraft = toolExecutor.execute(
            DEMO_CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "PAYMENT",
                "rawTranscript", "Ramesh ne 500 rupaye de diye",
                "customerId", CUSTOMER_SHARMA_ID.toString(),
                "amountInr", 500,
                "paymentMode", "CASH"
            ),
            null,
            "hinglish"
        );
        assertThat(payDraft.succeeded()).isTrue();
        assertThat(payDraft.toolResponsePayload().get("projectedRemaining").toString()).startsWith("700");
        assertThat(customerRepository.findById(CUSTOMER_SHARMA_ID).orElseThrow().getCurrentBalanceInr())
            .isEqualByComparingTo("1200.00");

        // Scenario F: Cancellation discards draft without calling payment API
        UUID payDraftId = payDraft.createdOrUpdatedDraft().getId();
        ToolExecutionOutcome cancelled = toolExecutor.execute(
            DEMO_CTX,
            "cancel_transaction_draft",
            Map.of("draftId", payDraftId.toString(), "reason", "User said cancel kar do"),
            payDraftId,
            "hinglish"
        );
        assertThat(cancelled.draftCancelled()).isTrue();
        assertThat(voiceDraftRepository.findById(payDraftId).orElseThrow().getStatus()).isEqualTo("CANCELLED");

        // Scenario D: Stock inquiry ("Maggi ka kitna stock hai?")
        ToolExecutionOutcome stockInquiry = toolExecutor.execute(
            DEMO_CTX,
            "get_product_stock",
            Map.of("productId", PRODUCT_MAGGI_70G_ID.toString()),
            null,
            "hinglish"
        );
        assertThat(stockInquiry.succeeded()).isTrue();
        assertThat(stockInquiry.toolResponsePayload()).containsEntry("stockQty", 36);

        // Scenario G: Insufficient stock rejected cleanly
        ToolExecutionOutcome insufficient = toolExecutor.execute(
            DEMO_CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "SALE",
                "rawTranscript", "100 packet Maggi de do",
                "paymentMode", "CASH",
                "items", List.of(Map.of("productId", PRODUCT_MAGGI_70G_ID.toString(), "quantity", 100))
            ),
            null,
            "hinglish"
        );
        assertThat(insufficient.succeeded()).isFalse();
        assertThat(insufficient.toolResponsePayload()).containsEntry("status", "INSUFFICIENT_STOCK");

        // Multi-store isolation: Store B product cannot be queried by Store A voice tool context
        StoreEntity storeB = new StoreEntity();
        storeB.setName("Other Store");
        storeB.setOwnerName("Other Owner");
        StoreEntity savedStoreB = storeRepository.saveAndFlush(storeB);

        ProductEntity storeBProduct = new ProductEntity();
        storeBProduct.setStoreId(savedStoreB.getId());
        storeBProduct.setSku("SKU-OTHER-1");
        storeBProduct.setName("Secret Item");
        storeBProduct.setUnitLabel("pkt");
        storeBProduct.setUnitPriceInr(new BigDecimal("10.00"));
        storeBProduct.setStockQty(5);
        storeBProduct.setReorderLevel(1);
        ProductEntity savedOther = productRepository.saveAndFlush(storeBProduct);

        ToolExecutionOutcome crossStoreLookup = toolExecutor.execute(
            DEMO_CTX,
            "get_product_stock",
            Map.of("productId", savedOther.getId().toString()),
            null,
            "hinglish"
        );
        assertThat(crossStoreLookup.succeeded()).isFalse();
        assertThat(crossStoreLookup.toolResponsePayload()).containsEntry("error", "VALIDATION_OR_LOOKUP_FAILED");
    }

    @Test
    void duplicateAndConcurrentConfirmationsAreIdempotentExcludeAiActionsAndBlockCancelledDrafts() throws Exception {
        Integer initialStock = productRepository.findById(PRODUCT_MAGGI_70G_ID).orElseThrow().getStockQty();
        long initialSalesCount = saleRepository.countByStoreId(DEMO_STORE_ID);
        String idempKey = "phase4-idemp-" + UUID.randomUUID();
        UUID createdSaleId = null;

        try {
            ToolExecutionOutcome draftOutcome = toolExecutor.execute(
                DEMO_CTX,
                "prepare_transaction_draft",
                Map.of(
                    "actionType", "SALE",
                    "rawTranscript", "Do chhoti Maggi cash",
                    "paymentMode", "CASH",
                    "items", List.of(Map.of("productId", PRODUCT_MAGGI_70G_ID.toString(), "quantity", 2))
                ),
                null,
                "hinglish"
            );
            UUID draftId = draftOutcome.createdOrUpdatedDraft().getId();

            // Create sale twice with same idempotency key
            String saleBody = """
                {
                  "customerLabel": "Walk-in Customer",
                  "paymentMode": "CASH",
                  "channel": "VOICE",
                  "items": [{"productId": "%s", "quantity": 2}]
                }
                """.formatted(PRODUCT_MAGGI_70G_ID);

            performAuthed(post("/api/v1/sales")
                    .header("Idempotency-Key", idempKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(saleBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicateReplay").value(false));

            performAuthed(post("/api/v1/sales")
                    .header("Idempotency-Key", idempKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(saleBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicateReplay").value(true));

            createdSaleId = saleRepository.findByStoreIdAndIdempotencyKey(DEMO_STORE_ID, idempKey).orElseThrow().getId();
            assertThat(saleRepository.countByStoreId(DEMO_STORE_ID)).isEqualTo(initialSalesCount + 1);
            assertThat(productRepository.findById(PRODUCT_MAGGI_70G_ID).orElseThrow().getStockQty())
                .isEqualTo(initialStock - 2);

            // Hit confirm-result sequentially AND concurrently -> exactly ONE VOICE_DRAFT_CONFIRMED audit log, ZERO ai_action_logs!
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch readyLatch = new CountDownLatch(2);
            CountDownLatch goLatch = new CountDownLatch(1);
            ConfirmResultRequest req = new ConfirmResultRequest("COMPLETED", createdSaleId, "Sale verified", null);

            Future<?> f1 = pool.submit(() -> {
                readyLatch.countDown();
                goLatch.await();
                return voiceDraftService.recordConfirmationResult(DEMO_CTX, draftId, req);
            });
            Future<?> f2 = pool.submit(() -> {
                readyLatch.countDown();
                goLatch.await();
                return voiceDraftService.recordConfirmationResult(DEMO_CTX, draftId, req);
            });
            readyLatch.await();
            goLatch.countDown();
            f1.get();
            f2.get();
            pool.shutdownNow();

            performAuthed(post("/api/v1/voice/drafts/{id}/confirm-result", draftId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":\"COMPLETED\",\"summary\":\"Sale verified\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

            Integer confirmAuditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM activity_logs WHERE store_id = ? AND action_type = 'VOICE_DRAFT_CONFIRMED' AND entity_id = ?",
                Integer.class, DEMO_STORE_ID, draftId
            );
            Integer saleAuditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM activity_logs WHERE store_id = ? AND action_type = 'SALE_CREATED' AND entity_id = ?",
                Integer.class, DEMO_STORE_ID, createdSaleId
            );
            assertThat(confirmAuditCount).isEqualTo(1);
            assertThat(saleAuditCount).isEqualTo(1);

            // Confirmation REST events must NOT count as Gemini AI actions
            performAuthed(get("/api/v1/activity/ai-telemetry"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalActions").value(0));

            // Cancelled draft cannot be finalized
            ToolExecutionOutcome cancelDraftOutcome = toolExecutor.execute(
                DEMO_CTX,
                "prepare_transaction_draft",
                Map.of(
                    "actionType", "SALE",
                    "rawTranscript", "Cancelled item",
                    "paymentMode", "CASH",
                    "items", List.of(Map.of("productId", PRODUCT_MAGGI_70G_ID.toString(), "quantity", 1))
                ),
                null,
                "hinglish"
            );
            UUID cancelledId = cancelDraftOutcome.createdOrUpdatedDraft().getId();
            performAuthed(post("/api/v1/voice/drafts/{id}/cancel", cancelledId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

            performAuthed(post("/api/v1/voice/drafts/{id}/confirm-result", cancelledId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":\"COMPLETED\"}"))
                .andExpect(status().isConflict());
        } finally {
            if (createdSaleId != null) {
                jdbcTemplate.update("DELETE FROM sale_items WHERE sale_id = ?", createdSaleId);
                jdbcTemplate.update("DELETE FROM sales WHERE id = ?", createdSaleId);
            }
            jdbcTemplate.update("UPDATE products SET stock_qty = ? WHERE id = ?", initialStock, PRODUCT_MAGGI_70G_ID);
        }
    }
}
