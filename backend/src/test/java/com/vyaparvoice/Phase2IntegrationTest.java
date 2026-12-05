package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductEntity;
import com.vyaparvoice.product.ProductRepository;
import com.vyaparvoice.sales.SaleDtos.CreateSaleRequest;
import com.vyaparvoice.sales.SaleDtos.SaleItemRequest;
import com.vyaparvoice.sales.SaleService;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import com.vyaparvoice.udhaar.CustomerEntity;
import com.vyaparvoice.udhaar.CustomerRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.vyaparvoice.security.JwtTokenService;

@SpringBootTest
@AutoConfigureMockMvc
class Phase2IntegrationTest {

    private static final UUID DEMO_STORE_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID SUPPLIER_MAHAVIR_ID = UUID.fromString("aaaa1111-1111-1111-1111-111111111111");
    private static final UUID PRODUCT_ATTA_ID = UUID.fromString("bbbb1001-1111-1111-1111-111111111111");
    private static final UUID PRODUCT_MILK_ID = UUID.fromString("bbbb1004-1111-1111-1111-111111111111");
    private static final UUID PRODUCT_MAGGI_70G_ID = UUID.fromString("bbbb1005-1111-1111-1111-111111111111");
    private static final UUID CUSTOMER_SHARMA_ID = UUID.fromString("cccc1001-1111-1111-1111-111111111111");
    private static final UUID CUSTOMER_VERMA_ID = UUID.fromString("cccc1002-1111-1111-1111-111111111111");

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
    private StoreRepository storeRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private SaleService saleService;

    @BeforeEach
    @AfterEach
    void restoreDemoBaseline() {
        TestDatabaseInitializer.assertIsolatedTestDatabase(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM activity_logs WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM approval_requests WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM purchase_order_items WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM purchase_orders WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM udhaar_ledger_entries WHERE store_id = ? AND id NOT IN (?, ?, ?)",
            DEMO_STORE_ID,
            UUID.fromString("dddd1001-1111-1111-1111-111111111111"),
            UUID.fromString("dddd1002-1111-1111-1111-111111111111"),
            UUID.fromString("dddd1003-1111-1111-1111-111111111111")
        );
        jdbcTemplate.update("DELETE FROM sale_items WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM sales WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM products WHERE store_id = ? AND sku LIKE 'SKU-TEST-%'", DEMO_STORE_ID);
        jdbcTemplate.update("UPDATE products SET stock_qty = 3 WHERE id = ?", PRODUCT_ATTA_ID);
        jdbcTemplate.update("UPDATE products SET stock_qty = 28 WHERE id = ?", PRODUCT_MILK_ID);
        jdbcTemplate.update("UPDATE products SET stock_qty = 36 WHERE id = ?", PRODUCT_MAGGI_70G_ID);
        jdbcTemplate.update("UPDATE customers SET current_balance_inr = 1200.00 WHERE id = ?", CUSTOMER_SHARMA_ID);
        jdbcTemplate.update("UPDATE customers SET current_balance_inr = 3400.00 WHERE id = ?", CUSTOMER_VERMA_ID);
        jdbcTemplate.update(
            "UPDATE stores SET po_approval_limit_inr = 10000.00, default_credit_limit_inr = 3500.00, po_confirmation_policy = 'CONFIRM_WITHIN_LIMIT' WHERE id = ?",
            DEMO_STORE_ID
        );
        jdbcTemplate.update("DELETE FROM stores WHERE id <> ?", DEMO_STORE_ID);
    }

    @Test
    void storeConfigurationRetrieveAndUpdate() throws Exception {
        String currentJson = performAuthed(get("/api/v1/stores/current"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").isNotEmpty())
            .andExpect(jsonPath("$.poApprovalLimitInr").value(10000.00))
            .andExpect(jsonPath("$.defaultCreditLimitInr").value(3500.00))
            .andReturn()
            .getResponse()
            .getContentAsString();
        String originalName = new com.fasterxml.jackson.databind.ObjectMapper()
            .readTree(currentJson)
            .path("name")
            .asText("Gupta Kirana");

        String updatePayload = """
            {
              "name": "Gupta Kirana & General Store",
              "ownerName": "Rajesh Gupta",
              "preferredLanguage": "hinglish",
              "poApprovalLimitInr": 10000.00,
              "defaultCreditLimitInr": 3500.00,
              "poConfirmationPolicy": "CONFIRM_WITHIN_LIMIT"
            }
            """;

        performAuthed(put("/api/v1/stores/current")
                .contentType(MediaType.APPLICATION_JSON)
                .content(updatePayload))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("Gupta Kirana & General Store"));

        // Restore original store name without overwriting manual dev data
        String restorePayload = updatePayload.replace("Gupta Kirana & General Store", originalName);
        performAuthed(put("/api/v1/stores/current")
                .contentType(MediaType.APPLICATION_JSON)
                .content(restorePayload))
            .andExpect(status().isOk());
    }

    @Test
    void inventorySearchReturnsMultipleMaggiVariantsWithoutAutoSelectAndValidatesStock() throws Exception {
        // Lookup single product stock
        performAuthed(get("/api/v1/products/{id}/stock", PRODUCT_MAGGI_70G_ID))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sku").value("SKU-1055"))
            .andExpect(jsonPath("$.stockQty").value(36));

        // Search "Maggi" returns all 3 variants with requiresClarification=true
        performAuthed(get("/api/v1/products/search").param("q", "Maggi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchCount").value(3))
            .andExpect(jsonPath("$.requiresClarification").value(true))
            .andExpect(jsonPath("$.matches[0].name").exists());

        // Low stock endpoint lists Atta, Salt, Oil
        performAuthed(get("/api/v1/products/low-stock"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].lowStock").value(true));

        // Negative stock adjustment rejected with 409
        performAuthed(post("/api/v1/products/{id}/stock-adjustments", PRODUCT_ATTA_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantityDelta\": -10, \"reason\": \"test over-deduct\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_STOCK"));

        // Negative quantity on create product rejected with 400
        performAuthed(post("/api/v1/products")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "sku": "SKU-TEST-NEG",
                      "name": "Invalid Item",
                      "unitLabel": "pkt",
                      "unitPriceInr": 10.00,
                      "stockQty": -1,
                      "reorderLevel": 2
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    void concurrentSalesPreventNegativeInventory() throws Exception {
        // Maggi 70g starts with 36 pkts. Two concurrent sales of 25 pkts each -> only 1 can succeed!
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch startGate = new CountDownLatch(1);
        StoreContext ctx = new StoreContext(DEMO_STORE_ID, "Rajesh Gupta", "OWNER", "CONCURRENCY_TEST");

        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                startGate.await();
                try {
                    saleService.createSale(
                        ctx,
                        new CreateSaleRequest(
                            null,
                            "Concurrent Buyer " + idx,
                            "CASH",
                            "QUICK_BILL",
                            "conc-sale-" + idx + "-" + UUID.randomUUID(),
                            List.of(new SaleItemRequest(PRODUCT_MAGGI_70G_ID, null, 25))
                        ),
                        null
                    );
                    return "SUCCESS";
                } catch (Exception ex) {
                    return ex.getClass().getSimpleName();
                }
            }));
        }

        startGate.countDown();
        List<String> outcomes = new ArrayList<>();
        for (Future<String> f : futures) {
            outcomes.add(f.get());
        }
        pool.shutdown();

        assertThat(outcomes).containsExactlyInAnyOrder("SUCCESS", "BusinessConflictException");
        ProductEntity updated = productRepository.findByIdAndStoreId(PRODUCT_MAGGI_70G_ID, DEMO_STORE_ID).orElseThrow();
        assertThat(updated.getStockQty()).isEqualTo(11);
    }

    @Test
    void salesLifecycleAtomicDeductionRollbackAndIdempotency() throws Exception {
        // 1. Successful sale computes backend total (2 * ₹27 + 2 * ₹14 = ₹82) and deducts stock
        String idempKey = "sale-idemp-" + UUID.randomUUID();
        String salePayload = """
            {
              "customerLabel": "Walk-in Customer",
              "paymentMode": "UPI",
              "channel": "QUICK_BILL",
              "items": [
                {"sku": "SKU-1104", "quantity": 2},
                {"sku": "SKU-1055", "quantity": 2}
              ]
            }
            """;

        MvcResult firstRes = performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", idempKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(salePayload))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.totalAmountInr").value(82.00))
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.duplicateReplay").value(false))
            .andReturn();

        String saleId = objectMapper.readTree(firstRes.getResponse().getContentAsString()).get("id").asText();

        // Verify stock deducted once
        assertThat(productRepository.findById(PRODUCT_MILK_ID).orElseThrow().getStockQty()).isEqualTo(26);
        assertThat(productRepository.findById(PRODUCT_MAGGI_70G_ID).orElseThrow().getStockQty()).isEqualTo(34);

        // 2. Duplicate idempotency key replays same sale without deducting stock again
        performAuthed(post("/api/v1/sales")
                .header("Idempotency-Key", idempKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(salePayload))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(saleId))
            .andExpect(jsonPath("$.duplicateReplay").value(true));

        assertThat(productRepository.findById(PRODUCT_MILK_ID).orElseThrow().getStockQty()).isEqualTo(26);

        // 3. Incorrect SKU rejected
        performAuthed(post("/api/v1/sales")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "paymentMode": "CASH",
                      "items": [{"sku": "SKU-DOES-NOT-EXIST", "quantity": 1}]
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_SKU"));

        // 4. Atomic rollback: item 1 valid (Milk qty 2), item 2 exceeds stock (Atta qty 99) -> Milk stays 26
        performAuthed(post("/api/v1/sales")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "paymentMode": "CASH",
                      "items": [
                        {"sku": "SKU-1104", "quantity": 2},
                        {"sku": "SKU-1042", "quantity": 99}
                      ]
                    }
                    """))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_STOCK"));

        assertThat(productRepository.findById(PRODUCT_MILK_ID).orElseThrow().getStockQty()).isEqualTo(26);
    }

    @Test
    void udhaarPartialFullOverpaymentIdempotencyAndCreditOverride() throws Exception {
        // Sharma Stores starts with ₹1,200 outstanding
        String payKey1 = "pay-" + UUID.randomUUID();
        performAuthed(post("/api/v1/customers/{id}/payments", CUSTOMER_SHARMA_ID)
                .header("Idempotency-Key", payKey1)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amountInr\": 500.00, \"paymentMode\": \"CASH\", \"note\": \"Partial payment\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.previousOutstanding").value(1200.00))
            .andExpect(jsonPath("$.paymentAmount").value(500.00))
            .andExpect(jsonPath("$.remainingOutstanding").value(700.00))
            .andExpect(jsonPath("$.transactionId").isNotEmpty());

        // Duplicate idempotency replay does not deduct again
        performAuthed(post("/api/v1/customers/{id}/payments", CUSTOMER_SHARMA_ID)
                .header("Idempotency-Key", payKey1)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amountInr\": 500.00, \"paymentMode\": \"CASH\", \"note\": \"Partial payment\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.remainingOutstanding").value(700.00))
            .andExpect(jsonPath("$.duplicateReplay").value(true));

        // Overpayment (> ₹700) rejected
        performAuthed(post("/api/v1/customers/{id}/payments", CUSTOMER_SHARMA_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amountInr\": 800.00, \"paymentMode\": \"CASH\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("OVERPAYMENT_NOT_ALLOWED"));

        // Credit within limit (₹700 + ₹300 = ₹1,000 <= ₹5,000) succeeds immediately
        performAuthed(post("/api/v1/customers/{id}/credits", CUSTOMER_SHARMA_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amountInr\": 300.00, \"note\": \"Additional goods\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.remainingOutstanding").value(1000.00));

        // Full payment clears remaining ₹1,000 -> ₹0.00 and reconciles ledger
        performAuthed(post("/api/v1/customers/{id}/payments", CUSTOMER_SHARMA_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amountInr\": 1000.00, \"paymentMode\": \"UPI\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.remainingOutstanding").value(0.00));

        performAuthed(get("/api/v1/customers/{id}/balance", CUSTOMER_SHARMA_ID))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.currentBalanceInr").value(0.00))
            .andExpect(jsonPath("$.reconciled").value(true));

        // Credit exceeding limit on Verma Dairy (₹3,400 / ₹3,500 limit, +₹500) creates approval request
        performAuthed(post("/api/v1/customers/{id}/credits", CUSTOMER_VERMA_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amountInr\": 500.00, \"note\": \"Monthly milk bill\"}"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
            .andExpect(jsonPath("$.approvalRequestId").isNotEmpty());
    }

    @Test
    void purchaseOrderThresholdApprovalAndRejectionWorkflow() throws Exception {
        // 1. High-value PO (> ₹10,000): 30 bags Atta @ ₹410 = ₹12,300
        String highValuePoJson = """
            {
              "supplierId": "%s",
              "sourceTranscript": "Mahavir se 30 bag atta mangwa lo",
              "items": [
                {"productId": "%s", "quantity": 30, "estimatedUnitCostInr": 410.00}
              ]
            }
            """.formatted(SUPPLIER_MAHAVIR_ID, PRODUCT_ATTA_ID);

        MvcResult draftRes = performAuthed(post("/api/v1/purchase-orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(highValuePoJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("DRAFT"))
            .andExpect(jsonPath("$.estimatedTotalInr").value(12300.00))
            .andReturn();

        String poId = objectMapper.readTree(draftRes.getResponse().getContentAsString()).get("id").asText();

        // Update draft to 25 bags = ₹10,250 (still above ₹10,000 threshold)
        String updatedPoJson = """
            {
              "supplierId": "%s",
              "sourceTranscript": "Mahavir se 25 bag atta mangwa lo",
              "items": [
                {"productId": "%s", "quantity": 25, "estimatedUnitCostInr": 410.00}
              ]
            }
            """.formatted(SUPPLIER_MAHAVIR_ID, PRODUCT_ATTA_ID);

        performAuthed(put("/api/v1/purchase-orders/{id}", poId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(updatedPoJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.estimatedTotalInr").value(10250.00));

        // Submit -> PENDING_APPROVAL (NOT APPROVED!)
        MvcResult submitRes = performAuthed(post("/api/v1/purchase-orders/{id}/submit", poId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
            .andExpect(jsonPath("$.approvalRequestId").isNotEmpty())
            .andReturn();

        String approvalId = objectMapper.readTree(submitRes.getResponse().getContentAsString())
            .get("approvalRequestId").asText();

        // Unauthenticated caller cannot approve (401)
        this.mockMvc.perform(post("/api/v1/approvals/{id}/approve", approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"unauthenticated attempt\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"));

        // Owner approves -> PO becomes APPROVED (spoofed client X-Actor-Role header is ignored)
        performAuthed(post("/api/v1/approvals/{id}/approve", approvalId)
                .header("X-Actor-Role", "STAFF")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Stock needed for weekend\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("APPROVED"));

        performAuthed(get("/api/v1/purchase-orders/{id}", poId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("APPROVED"))
            .andExpect(jsonPath("$.approvedBy").value("Rajesh Gupta"));

        // Duplicate approve rejected (409)
        performAuthed(post("/api/v1/approvals/{id}/approve", approvalId))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("APPROVAL_ALREADY_DECIDED"));

        // Modification after approval rejected (409)
        performAuthed(put("/api/v1/purchase-orders/{id}", poId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(updatedPoJson))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("PO_NOT_EDITABLE"));

        // 2. Second high-value PO -> rejected with reason
        MvcResult secondDraft = performAuthed(post("/api/v1/purchase-orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(highValuePoJson))
            .andExpect(status().isCreated())
            .andReturn();
        String secondPoId = objectMapper.readTree(secondDraft.getResponse().getContentAsString()).get("id").asText();

        MvcResult secondSubmit = performAuthed(post("/api/v1/purchase-orders/{id}/submit", secondPoId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
            .andReturn();
        String secondApprovalId = objectMapper.readTree(secondSubmit.getResponse().getContentAsString())
            .get("approvalRequestId").asText();

        performAuthed(post("/api/v1/approvals/{id}/reject", secondApprovalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Already sufficient stock in back room\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REJECTED"));

        performAuthed(get("/api/v1/purchase-orders/{id}", secondPoId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REJECTED"))
            .andExpect(jsonPath("$.rejectionReason").value("Already sufficient stock in back room"));

        // 3. Within-threshold PO (<= ₹10,000) -> CONFIRMED (not APPROVED)
        String lowPoJson = """
            {
              "supplierId": "%s",
              "items": [
                {"productId": "%s", "quantity": 10, "estimatedUnitCostInr": 410.00}
              ]
            }
            """.formatted(SUPPLIER_MAHAVIR_ID, PRODUCT_ATTA_ID);

        MvcResult lowDraft = performAuthed(post("/api/v1/purchase-orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(lowPoJson))
            .andExpect(status().isCreated())
            .andReturn();
        String lowPoId = objectMapper.readTree(lowDraft.getResponse().getContentAsString()).get("id").asText();

        performAuthed(post("/api/v1/purchase-orders/{id}/submit", lowPoId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CONFIRMED"));

        // Verify activity audit trail recorded actions
        performAuthed(get("/api/v1/activity"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content").isArray())
            .andExpect(jsonPath("$.totalElements").value(org.hamcrest.Matchers.greaterThanOrEqualTo(5)));
    }

    @Test
    void multiStoreIsolationRejectsCrossStoreAccess() throws Exception {
        // Create Store B directly in database
        StoreEntity storeB = new StoreEntity();
        storeB.setName("Lakshmi Supermart");
        storeB.setOwnerName("Lakshmi Devi");
        storeB.setPreferredLanguage("en");
        StoreEntity savedStoreB = storeRepository.saveAndFlush(storeB);

        ProductEntity storeBProduct = new ProductEntity();
        storeBProduct.setStoreId(savedStoreB.getId());
        storeBProduct.setSku("SKU-B-999");
        storeBProduct.setName("Store B Exclusive Item");
        storeBProduct.setUnitLabel("pkt");
        storeBProduct.setUnitPriceInr(new BigDecimal("99.00"));
        storeBProduct.setStockQty(20);
        storeBProduct.setReorderLevel(5);
        ProductEntity savedStoreBProduct = productRepository.saveAndFlush(storeBProduct);

        CustomerEntity storeBCustomer = new CustomerEntity();
        storeBCustomer.setStoreId(savedStoreB.getId());
        storeBCustomer.setName("Store B Customer");
        storeBCustomer.setCurrentBalanceInr(new BigDecimal("500.00"));
        CustomerEntity savedStoreBCustomer = customerRepository.saveAndFlush(storeBCustomer);

        // 1. Store A caller cannot access Store B product or customer (404)
        performAuthed(get("/api/v1/products/{id}", savedStoreBProduct.getId()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("PRODUCT_NOT_FOUND"));

        performAuthed(get("/api/v1/customers/{id}", savedStoreBCustomer.getId()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("CUSTOMER_NOT_FOUND"));

        // 2. Store A caller cannot create a sale using Store B's product
        performAuthed(post("/api/v1/sales")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "paymentMode": "CASH",
                      "items": [{"productId": "%s", "quantity": 1}]
                    }
                    """.formatted(savedStoreBProduct.getId())))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("PRODUCT_NOT_FOUND"));

        // 3. Store A list endpoints never leak Store B records
        MvcResult productList = performAuthed(get("/api/v1/products")).andExpect(status().isOk()).andReturn();
        JsonNode productsNode = objectMapper.readTree(productList.getResponse().getContentAsString()).get("content");
        assertThat(productsNode.toString()).doesNotContain(savedStoreBProduct.getSku());

        // 4. Spoofing X-Store-Id for Store B is rejected with 403 STORE_ACCESS_DENIED
        performAuthed(get("/api/v1/products")
                .header("X-Store-Id", savedStoreB.getId().toString()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("STORE_ACCESS_DENIED"));
    }
}
