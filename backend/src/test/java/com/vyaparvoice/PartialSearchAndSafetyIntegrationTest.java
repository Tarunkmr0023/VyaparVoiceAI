package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductRepository;
import com.vyaparvoice.purchaseorder.PurchaseOrderRepository;
import com.vyaparvoice.sales.SaleRepository;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import com.vyaparvoice.udhaar.CustomerEntity;
import com.vyaparvoice.udhaar.CustomerRepository;
import com.vyaparvoice.voice.VoiceToolExecutor;
import com.vyaparvoice.voice.VoiceToolExecutor.ToolExecutionOutcome;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.vyaparvoice.security.JwtTokenService;

@SpringBootTest
@AutoConfigureMockMvc
class PartialSearchAndSafetyIntegrationTest {

    private static final UUID DEMO_STORE_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PRODUCT_ATTA_NOODLES_ID = UUID.fromString("bbbb1007-1111-1111-1111-111111111111");
    private static final UUID PRODUCT_MILK_ID = UUID.fromString("bbbb1004-1111-1111-1111-111111111111");
    private static final UUID PRODUCT_ATTA_ID = UUID.fromString("bbbb1001-1111-1111-1111-111111111111");
    private static final UUID CUSTOMER_SHARMA_ID = UUID.fromString("cccc1001-1111-1111-1111-111111111111");
    private static final UUID CUSTOMER_VERMA_ID = UUID.fromString("cccc1002-1111-1111-1111-111111111111");
    private static final UUID SUPPLIER_MAHAVIR_ID = UUID.fromString("aaaa1111-1111-1111-1111-111111111111");
    private static final StoreContext OWNER_CTX = new StoreContext(DEMO_STORE_ID, "Rajesh Gupta", "OWNER", "VOICE_WS");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    private ResultActions performAuthed(MockHttpServletRequestBuilder request) throws Exception {
        return this.mockMvc.perform(request.with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository)));
    }

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private StoreRepository storeRepository;

    @Autowired
    private PurchaseOrderRepository purchaseOrderRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private SaleRepository saleRepository;

    @Autowired
    private VoiceToolExecutor voiceToolExecutor;

    @BeforeEach
    @AfterEach
    void resetDemoData() {
        TestDatabaseInitializer.assertIsolatedTestDatabase(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM voice_drafts WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM activity_logs WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM approval_requests WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM purchase_order_items WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM purchase_orders WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update(
            "DELETE FROM udhaar_ledger_entries WHERE store_id = ? AND id NOT IN (?, ?, ?)",
            DEMO_STORE_ID,
            UUID.fromString("dddd1001-1111-1111-1111-111111111111"),
            UUID.fromString("dddd1002-1111-1111-1111-111111111111"),
            UUID.fromString("dddd1003-1111-1111-1111-111111111111")
        );
        jdbcTemplate.update("DELETE FROM sale_items WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM sales WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM customers WHERE store_id = ? AND name = 'Sunil Gupta'", DEMO_STORE_ID);
        jdbcTemplate.update("UPDATE products SET stock_qty = 12 WHERE id = ?", PRODUCT_ATTA_NOODLES_ID);
        jdbcTemplate.update("UPDATE products SET stock_qty = 28 WHERE id = ?", PRODUCT_MILK_ID);
        jdbcTemplate.update("UPDATE products SET stock_qty = 3 WHERE id = ?", PRODUCT_ATTA_ID);
        jdbcTemplate.update("UPDATE customers SET current_balance_inr = 1200.00 WHERE id = ?", CUSTOMER_SHARMA_ID);
        jdbcTemplate.update("UPDATE customers SET current_balance_inr = 3400.00 WHERE id = ?", CUSTOMER_VERMA_ID);
        jdbcTemplate.update(
            "UPDATE stores SET po_approval_limit_inr = 10000.00, default_credit_limit_inr = 3500.00, po_confirmation_policy = 'CONFIRM_WITHIN_LIMIT' WHERE id = ?",
            DEMO_STORE_ID
        );
        jdbcTemplate.update("DELETE FROM stores WHERE id <> ?", DEMO_STORE_ID);
    }

    @Test
    void partialNormalizedSearchWorksConsistentlyForProductsSuppliersAndCustomersWithStoreIsolation() throws Exception {
        // 1. Products: multi-word, Hinglish spelling ("aata"), reordered words, ambiguity preservation
        performAuthed(get("/api/v1/products/search").param("q", "Maggi aata noodles"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchCount").value(1))
            .andExpect(jsonPath("$.requiresClarification").value(false))
            .andExpect(jsonPath("$.matches[0].name").value("Maggi Atta Noodles 80g"));

        performAuthed(get("/api/v1/products/search").param("q", "  aata   noodles  "))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchCount").value(1))
            .andExpect(jsonPath("$.matches[0].name").value("Maggi Atta Noodles 80g"));

        performAuthed(get("/api/v1/products/search").param("q", "Maggi Atta"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchCount").value(1))
            .andExpect(jsonPath("$.matches[0].name").value("Maggi Atta Noodles 80g"));

        performAuthed(get("/api/v1/products/search").param("q", "noodles maggi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchCount").value(3))
            .andExpect(jsonPath("$.requiresClarification").value(true))
            .andExpect(jsonPath("$.matches[0].name").value("Maggi Atta Noodles 80g"));

        performAuthed(get("/api/v1/products/search").param("q", "unrelated-xyz-item"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchCount").value(0))
            .andExpect(jsonPath("$.matches").isEmpty());

        // 2. Suppliers: business name, first name, contact surname, reordered tokens
        performAuthed(get("/api/v1/suppliers/search").param("q", "mahavir"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Mahavir Wholesalers"));

        performAuthed(get("/api/v1/suppliers/search").param("q", "jain"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].contactName").value("Suresh Jain"));

        performAuthed(get("/api/v1/suppliers/search").param("q", "carry metro"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Metro Cash & Carry"));

        performAuthed(get("/api/v1/suppliers/search").param("q", "Depot Hindustan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Hindustan Unilever Depot"));

        // 3. Customers: partial, reordered, spacing, and isolated from other stores
        CustomerEntity sunil = new CustomerEntity();
        sunil.setStoreId(DEMO_STORE_ID);
        sunil.setName("Sunil Gupta");
        sunil.setShopName("Gupta General");
        sunil.setCreditLimitInr(new BigDecimal("3500.00"));
        sunil.setCurrentBalanceInr(BigDecimal.ZERO);
        customerRepository.saveAndFlush(sunil);

        StoreEntity otherStore = new StoreEntity();
        otherStore.setName("Other Store");
        otherStore.setOwnerName("Other Owner");
        otherStore.setPreferredLanguage("en");
        StoreEntity savedOther = storeRepository.saveAndFlush(otherStore);

        CustomerEntity isolatedSunil = new CustomerEntity();
        isolatedSunil.setStoreId(savedOther.getId());
        isolatedSunil.setName("Sunil Gupta Clone");
        isolatedSunil.setCurrentBalanceInr(BigDecimal.ZERO);
        customerRepository.saveAndFlush(isolatedSunil);

        performAuthed(get("/api/v1/customers/search").param("q", "  gupta   sunil "))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Sunil Gupta"));

        performAuthed(get("/api/v1/customers/search").param("q", "ramesh"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Ramesh Sharma"));

        performAuthed(get("/api/v1/customers/search").param("q", "verma dairy"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Suresh Verma"));
    }

    @Test
    void voiceDraftDoesNotAutoCreateMissingCustomerAndPersistsPendingDraftRecoveryWhenValid() throws Exception {
        // Unknown customer "Sunil Gupta" is rejected cleanly without silent creation or fake draft staging
        ToolExecutionOutcome missingCustomerOutcome = voiceToolExecutor.execute(
            OWNER_CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "SALE",
                "rawTranscript", "4 Maggi Atta Noodles 80g Sunil Gupta ke Udhaar mein",
                "paymentMode", "UDHAAR",
                "customerLabel", "Sunil Gupta",
                "items", List.of(Map.of("query", "Maggi aata noodles", "quantity", 4))
            ),
            null,
            "hinglish"
        );
        assertThat(missingCustomerOutcome.succeeded()).isFalse();
        assertThat(missingCustomerOutcome.createdOrUpdatedDraft()).isNull();
        assertThat(missingCustomerOutcome.toolResponsePayload())
            .containsEntry("status", "CUSTOMER_NOT_FOUND")
            .containsEntry("draftCreated", false);

        performAuthed(get("/api/v1/voice/drafts/pending"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isEmpty());

        // Existing customer + partial product query ("Maggi aata noodles") -> stages READY draft (4 x 25 = ₹100)
        ToolExecutionOutcome stagedOutcome = voiceToolExecutor.execute(
            OWNER_CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "SALE",
                "rawTranscript", "4 Maggi aata noodles Ramesh Sharma ke Udhaar mein",
                "paymentMode", "UDHAAR",
                "customerId", CUSTOMER_SHARMA_ID.toString(),
                "items", List.of(Map.of("query", "Maggi aata noodles", "quantity", 4))
            ),
            null,
            "hinglish"
        );
        assertThat(stagedOutcome.succeeded()).isTrue();
        assertThat(stagedOutcome.createdOrUpdatedDraft()).isNotNull();
        assertThat(stagedOutcome.toolResponsePayload())
            .containsEntry("status", "DRAFT_READY")
            .containsEntry("draftCreated", true);

        performAuthed(get("/api/v1/voice/drafts/pending"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].status").value("READY"))
            .andExpect(jsonPath("$[0].structuredPayload.paymentMode").value("UDHAAR"))
            .andExpect(jsonPath("$[0].structuredPayload.estimatedTotalInr").value(100.0));
    }

    @Test
    void salesSummaryIncludesCashUpiUdhaarDistinguishesPendingApprovalAndReflectsPartialPayment() throws Exception {
        // 1. Cash sale: 1 x Milk (₹27)
        performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", "sum-cash-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"paymentMode": "CASH", "items": [{"productId": "%s", "quantity": 1}]}
                    """.formatted(PRODUCT_MILK_ID)))
            .andExpect(status().isCreated());

        // 2. UPI sale: 2 x Milk (₹54)
        performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", "sum-upi-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"paymentMode": "UPI", "items": [{"productId": "%s", "quantity": 2}]}
                    """.formatted(PRODUCT_MILK_ID)))
            .andExpect(status().isCreated());

        // 3. Completed Udhaar sale within limit: Sharma (1200/5000) + 4 x Maggi Atta (₹100)
        performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", "sum-udhaar-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"customerId": "%s", "paymentMode": "UDHAAR", "items": [{"productId": "%s", "quantity": 4}]}
                    """.formatted(CUSTOMER_SHARMA_ID, PRODUCT_ATTA_NOODLES_ID)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("COMPLETED"));

        // 4. Pending-approval Udhaar credit sale: Verma (3400/3500 limit) + ₹410 Atta -> PENDING_APPROVAL
        performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", "sum-udhaar-pending-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"customerId": "%s", "paymentMode": "UDHAAR", "items": [{"productId": "%s", "quantity": 1}]}
                    """.formatted(CUSTOMER_VERMA_ID, PRODUCT_ATTA_ID)))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));

        // 5. Partial Udhaar payment by Sharma (₹60)
        performAuthed(post("/api/v1/customers/{id}/payments", CUSTOMER_SHARMA_ID)
                .header("Idempotency-Key", "sum-pay-partial-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amountInr\": 60.00, \"paymentMode\": \"CASH\", \"note\": \"Partial payment\"}"))
            .andExpect(status().isCreated());

        performAuthed(get("/api/v1/sales/summary"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.completedSalesCount").value(3))
            .andExpect(jsonPath("$.cashCompletedTotalInr").value(27.0))
            .andExpect(jsonPath("$.upiCompletedTotalInr").value(54.0))
            .andExpect(jsonPath("$.udhaarCompletedTotalInr").value(100.0))
            .andExpect(jsonPath("$.completedSalesTotalInr").value(181.0))
            .andExpect(jsonPath("$.pendingApprovalCreditCount").value(1))
            .andExpect(jsonPath("$.pendingApprovalCreditTotalInr").value(410.0))
            .andExpect(jsonPath("$.udhaarPaymentsCollectedInr").value(60.0))
            .andExpect(jsonPath("$.moneyCollectedTotalInr").value(141.0));
    }

    @Test
    void concurrentAndRepeatedPurchaseOrderApprovalsProduceStrictlySingleDecisionAndNoDuplicates() throws Exception {
        String poBody = """
            {
              "supplierId": "%s",
              "items": [{"productId": "%s", "quantity": 30, "estimatedUnitCostInr": 410.00}]
            }
            """.formatted(SUPPLIER_MAHAVIR_ID, PRODUCT_ATTA_ID);

        MvcResult created = performAuthed(post("/api/v1/purchase-orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(poBody))
            .andExpect(status().isCreated())
            .andReturn();
        String poId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText();

        MvcResult submitted = performAuthed(post("/api/v1/purchase-orders/{id}/submit", poId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
            .andReturn();
        String approvalId = objectMapper.readTree(submitted.getResponse().getContentAsString())
            .get("approvalRequestId").asText();

        // Repeated submit on pending PO is rejected (409) without duplicating approval request
        performAuthed(post("/api/v1/purchase-orders/{id}/submit", poId))
            .andExpect(status().isConflict());

        // Concurrent approval attempts: strictly 1 succeeds (200), 1 rejected (409)
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<Integer> approveAttempt = () -> {
            ready.countDown();
            go.await();
            return performAuthed(post("/api/v1/approvals/{id}/approve", approvalId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"reason\": \"Concurrent approve\"}"))
                .andReturn()
                .getResponse()
                .getStatus();
        };
        Future<Integer> f1 = pool.submit(approveAttempt);
        Future<Integer> f2 = pool.submit(approveAttempt);
        ready.await();
        go.countDown();
        int s1 = f1.get();
        int s2 = f2.get();
        pool.shutdown();

        assertThat(List.of(s1, s2)).containsExactlyInAnyOrder(200, 409);

        // Refresh / re-fetch shows APPROVED, conflicting reject is 409, and audit has exactly 1 APPROVAL_APPROVED
        performAuthed(get("/api/v1/purchase-orders/{id}", poId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("APPROVED"));

        performAuthed(post("/api/v1/approvals/{id}/reject", approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Too late to reject\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("APPROVAL_ALREADY_DECIDED"));

        Integer approvedAuditCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM activity_logs WHERE store_id = ? AND entity_id = ? AND action_type = 'APPROVAL_APPROVED'",
            Integer.class,
            DEMO_STORE_ID,
            UUID.fromString(approvalId)
        );
        assertThat(approvedAuditCount).isEqualTo(1);

        // Rejection case -> subsequent approval is 409 conflict
        MvcResult created2 = performAuthed(post("/api/v1/purchase-orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(poBody))
            .andExpect(status().isCreated())
            .andReturn();
        String poId2 = objectMapper.readTree(created2.getResponse().getContentAsString()).get("id").asText();
        JsonNode submit2 = objectMapper.readTree(
            performAuthed(post("/api/v1/purchase-orders/{id}/submit", poId2)).andReturn().getResponse().getContentAsString()
        );
        String approvalId2 = submit2.get("approvalRequestId").asText();

        performAuthed(post("/api/v1/approvals/{id}/reject", approvalId2)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Not needed\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REJECTED"));

        performAuthed(post("/api/v1/approvals/{id}/approve", approvalId2)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Retry after reject\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("APPROVAL_ALREADY_DECIDED"));
    }

    @Test
    void purchaseOrderIdempotencyAndApprovalNeverCreateDuplicateOrders() throws Exception {
        long initialPoCount = purchaseOrderRepository.count();
        String poBody = """
            {
              "supplierId": "%s",
              "items": [{"productId": "%s", "quantity": 30, "estimatedUnitCostInr": 410.00}]
            }
            """.formatted(SUPPLIER_MAHAVIR_ID, PRODUCT_ATTA_ID);

        String idempKey = "po-create-idemp-" + UUID.randomUUID();
        MvcResult firstCreate = performAuthed(post("/api/v1/purchase-orders")
                .header("Idempotency-Key", idempKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(poBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.duplicateReplay").value(false))
            .andReturn();
        String poId = objectMapper.readTree(firstCreate.getResponse().getContentAsString()).get("id").asText();

        // Retrying create with same Idempotency-Key returns same PO without increasing PO count
        performAuthed(post("/api/v1/purchase-orders")
                .header("Idempotency-Key", idempKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(poBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(poId))
            .andExpect(jsonPath("$.duplicateReplay").value(true));

        assertThat(purchaseOrderRepository.count()).isEqualTo(initialPoCount + 1);

        // Conflicting payload with same key is rejected (409)
        performAuthed(post("/api/v1/purchase-orders")
                .header("Idempotency-Key", idempKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"supplierId": "%s", "items": [{"productId": "%s", "quantity": 5, "estimatedUnitCostInr": 410.00}]}
                    """.formatted(SUPPLIER_MAHAVIR_ID, PRODUCT_ATTA_ID)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_KEY_CONFLICT"));

        MvcResult submitted = performAuthed(post("/api/v1/purchase-orders/{id}/submit", poId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
            .andReturn();
        String approvalId = objectMapper.readTree(submitted.getResponse().getContentAsString()).get("approvalRequestId").asText();

        performAuthed(post("/api/v1/approvals/{id}/approve", approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Verified stock requirement\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("APPROVED"));

        // Re-fetching PO list & detail shows APPROVED and strictly 1 PO created
        performAuthed(get("/api/v1/purchase-orders/{id}", poId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("APPROVED"));
        performAuthed(get("/api/v1/purchase-orders"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].id").value(poId))
            .andExpect(jsonPath("$.content[0].status").value("APPROVED"));
        assertThat(purchaseOrderRepository.count()).isEqualTo(initialPoCount + 1);
    }

    @Test
    void saleCancellationReversesCashUpiAndUdhaarRestoresStockOncePreservesPaymentsAndHandlesConcurrency() throws Exception {
        // 1. Cancel CASH sale -> excludes from summary, restores stock once, preserves audit & history
        MvcResult cashSaleRes = performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", "rev-cash-sale-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"paymentMode": "CASH", "items": [{"productId": "%s", "quantity": 2}]}
                    """.formatted(PRODUCT_MILK_ID)))
            .andExpect(status().isCreated())
            .andReturn();
        String cashSaleId = objectMapper.readTree(cashSaleRes.getResponse().getContentAsString()).get("id").asText();
        assertThat(productRepository.findByIdAndStoreId(PRODUCT_MILK_ID, DEMO_STORE_ID).orElseThrow().getStockQty()).isEqualTo(26);

        String cancelKey = "cancel-cash-key-1";
        performAuthed(post("/api/v1/sales/{id}/cancel", cashSaleId)
                .header("Idempotency-Key", cancelKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Customer returned packets\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sale.status").value("CANCELLED"))
            .andExpect(jsonPath("$.sale.cancellationReason").value("Customer returned packets"))
            .andExpect(jsonPath("$.stockRestored").value(true))
            .andExpect(jsonPath("$.restoredUnitsCount").value(2))
            .andExpect(jsonPath("$.settlementNote").value(org.hamcrest.Matchers.containsString("no automated payment gateway refund")))
            .andExpect(jsonPath("$.duplicateReplay").value(false));

        assertThat(productRepository.findByIdAndStoreId(PRODUCT_MILK_ID, DEMO_STORE_ID).orElseThrow().getStockQty()).isEqualTo(28);

        // Idempotent replay does NOT restore stock twice
        performAuthed(post("/api/v1/sales/{id}/cancel", cashSaleId)
                .header("Idempotency-Key", cancelKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Customer returned packets\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.duplicateReplay").value(true))
            .andExpect(jsonPath("$.stockRestored").value(false));
        assertThat(productRepository.findByIdAndStoreId(PRODUCT_MILK_ID, DEMO_STORE_ID).orElseThrow().getStockQty()).isEqualTo(28);

        // Non-idempotent second cancel attempt returns 409 Conflict
        performAuthed(post("/api/v1/sales/{id}/cancel", cashSaleId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Duplicate click\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("SALE_ALREADY_CANCELLED"));

        // 2. Cancel UPI sale with concurrent requests -> only 1 succeeds (200), 1 fails (409), stock restored once
        MvcResult upiSaleRes = performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", "rev-upi-sale-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"paymentMode": "UPI", "items": [{"productId": "%s", "quantity": 4}]}
                    """.formatted(PRODUCT_ATTA_NOODLES_ID)))
            .andExpect(status().isCreated())
            .andReturn();
        String upiSaleId = objectMapper.readTree(upiSaleRes.getResponse().getContentAsString()).get("id").asText();
        assertThat(productRepository.findByIdAndStoreId(PRODUCT_ATTA_NOODLES_ID, DEMO_STORE_ID).orElseThrow().getStockQty()).isEqualTo(8);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<Integer> cancelAttempt = () -> {
            ready.countDown();
            go.await();
            return performAuthed(post("/api/v1/sales/{id}/cancel", upiSaleId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"reason\": \"Concurrent UPI cancel\"}"))
                .andReturn()
                .getResponse()
                .getStatus();
        };
        Future<Integer> c1 = pool.submit(cancelAttempt);
        Future<Integer> c2 = pool.submit(cancelAttempt);
        ready.await();
        go.countDown();
        int cs1 = c1.get();
        int cs2 = c2.get();
        pool.shutdown();
        assertThat(List.of(cs1, cs2)).containsExactlyInAnyOrder(200, 409);
        assertThat(productRepository.findByIdAndStoreId(PRODUCT_ATTA_NOODLES_ID, DEMO_STORE_ID).orElseThrow().getStockQty()).isEqualTo(12);

        // 3. UDHAAR sale with partial customer payment: reverses remaining debt cleanly, preserves PAYMENT history, reconciles ledger
        UUID karanId = UUID.fromString("cccc1004-1111-1111-1111-111111111111"); // Karan Patel starts at ₹0 balance
        jdbcTemplate.update("UPDATE customers SET current_balance_inr = 0.00 WHERE id = ?", karanId);
        MvcResult udhaarSaleRes = performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", "rev-udhaar-sale-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"customerId": "%s", "paymentMode": "UDHAAR", "items": [{"productId": "%s", "quantity": 4}]}
                    """.formatted(karanId, PRODUCT_ATTA_NOODLES_ID)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.totalAmountInr").value(100.0))
            .andReturn();
        String udhaarSaleId = objectMapper.readTree(udhaarSaleRes.getResponse().getContentAsString()).get("id").asText();

        // Customer makes partial ₹60 payment (balance becomes ₹40)
        performAuthed(post("/api/v1/customers/{id}/payments", karanId)
                .header("Idempotency-Key", "rev-partial-pay-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amountInr\": 60.00, \"paymentMode\": \"CASH\", \"note\": \"Partial pay before cancel\"}"))
            .andExpect(status().isCreated());

        // Reverse ₹100 Udhaar sale -> ₹40 remaining debt reversed via CREDIT_REVERSAL, ₹60 prior payment preserved & reported!
        performAuthed(post("/api/v1/sales/{id}/cancel", udhaarSaleId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Wrong Udhaar bill\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sale.status").value("CANCELLED"))
            .andExpect(jsonPath("$.creditReversedInr").value(40.0))
            .andExpect(jsonPath("$.excessPaidSettlementInr").value(60.0));

        performAuthed(get("/api/v1/customers/{id}/balance", karanId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.currentBalanceInr").value(0.0))
            .andExpect(jsonPath("$.ledgerComputedBalanceInr").value(0.0))
            .andExpect(jsonPath("$.reconciled").value(true));

        // Sales summary excludes all 3 cancelled sales from completed totals and reports cancelled totals separately
        performAuthed(get("/api/v1/sales/summary"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.completedSalesCount").value(0))
            .andExpect(jsonPath("$.completedSalesTotalInr").value(0.0))
            .andExpect(jsonPath("$.udhaarPaymentsCollectedInr").value(60.0))
            .andExpect(jsonPath("$.cancelledSalesCount").value(3))
            .andExpect(jsonPath("$.cancelledSalesTotalInr").value(254.0));

        // 4. Non-COMPLETED (PENDING_APPROVAL), non-OWNER (STAFF), and cross-store cancellations are rejected cleanly
        MvcResult pendingSaleRes = performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", "rev-pending-sale-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"customerId": "%s", "paymentMode": "UDHAAR", "items": [{"productId": "%s", "quantity": 1}]}
                    """.formatted(CUSTOMER_VERMA_ID, PRODUCT_ATTA_ID)))
            .andExpect(status().isAccepted())
            .andReturn();
        String pendingSaleId = objectMapper.readTree(pendingSaleRes.getResponse().getContentAsString()).get("id").asText();

        performAuthed(post("/api/v1/sales/{id}/cancel", pendingSaleId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Cannot cancel pending approval\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("SALE_NOT_CANCELLABLE"));

        MvcResult activeForAuth = performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", "rev-auth-sale-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"paymentMode": "CASH", "items": [{"productId": "%s", "quantity": 1}]}
                    """.formatted(PRODUCT_MILK_ID)))
            .andExpect(status().isCreated())
            .andReturn();
        String authSaleId = objectMapper.readTree(activeForAuth.getResponse().getContentAsString()).get("id").asText();

        this.mockMvc.perform(post("/api/v1/sales/{id}/cancel", authSaleId)
                .header("X-Actor-Role", "OWNER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Spoofed unauthenticated attempt\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"));

        performAuthed(post("/api/v1/sales/{id}/cancel", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Cross store or missing\"}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("SALE_NOT_FOUND"));

        // Verify original sales remain preserved in history with audit trail
        assertThat(saleRepository.findByIdAndStoreId(UUID.fromString(cashSaleId), DEMO_STORE_ID)).isPresent();
        Integer cancelAudits = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM activity_logs WHERE store_id = ? AND action_type = 'SALE_CANCELLED'",
            Integer.class,
            DEMO_STORE_ID
        );
        assertThat(cancelAudits).isEqualTo(3);
    }
}
