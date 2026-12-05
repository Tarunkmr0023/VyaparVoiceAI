package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductAliasEntity;
import com.vyaparvoice.product.ProductAliasRepository;
import com.vyaparvoice.product.ProductEntity;
import com.vyaparvoice.product.ProductRepository;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import com.vyaparvoice.udhaar.CustomerEntity;
import com.vyaparvoice.udhaar.CustomerRepository;
import com.vyaparvoice.udhaar.UdhaarLedgerEntryEntity;
import com.vyaparvoice.udhaar.UdhaarLedgerEntryRepository;
import com.vyaparvoice.voice.VoiceToolExecutor;
import com.vyaparvoice.voice.VoiceToolExecutor.ToolExecutionOutcome;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.vyaparvoice.security.JwtTokenService;

@SpringBootTest
@AutoConfigureMockMvc
class CatalogSearchCompletenessIntegrationTest {

    private static final UUID DEMO_STORE_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final StoreContext OWNER_CTX = new StoreContext(DEMO_STORE_ID, "Rajesh Gupta", "OWNER", "VOICE_WS");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    private ResultActions performAuthed(MockHttpServletRequestBuilder request) throws Exception {
        return this.mockMvc.perform(request.with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository)));
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StoreRepository storeRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private UdhaarLedgerEntryRepository ledgerRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private ProductAliasRepository productAliasRepository;

    @Autowired
    private VoiceToolExecutor voiceToolExecutor;

    @BeforeEach
    @AfterEach
    void cleanupCatalogSearchFixtures() {
        TestDatabaseInitializer.assertIsolatedTestDatabase(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM activity_logs WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM ai_action_logs WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM voice_drafts WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update(
            "DELETE FROM udhaar_ledger_entries WHERE store_id = ? AND id NOT IN (?, ?, ?)",
            DEMO_STORE_ID,
            UUID.fromString("dddd1001-1111-1111-1111-111111111111"),
            UUID.fromString("dddd1002-1111-1111-1111-111111111111"),
            UUID.fromString("dddd1003-1111-1111-1111-111111111111")
        );
        jdbcTemplate.update(
            "DELETE FROM customers WHERE store_id = ? AND id NOT IN (?, ?, ?, ?)",
            DEMO_STORE_ID,
            UUID.fromString("cccc1001-1111-1111-1111-111111111111"),
            UUID.fromString("cccc1002-1111-1111-1111-111111111111"),
            UUID.fromString("cccc1003-1111-1111-1111-111111111111"),
            UUID.fromString("cccc1004-1111-1111-1111-111111111111")
        );
        jdbcTemplate.update("DELETE FROM product_aliases WHERE store_id = ? AND alias LIKE 'testalias-%'", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM products WHERE store_id = ? AND sku LIKE 'SKU-CAT-%'", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM stores WHERE id <> ?", DEMO_STORE_ID);
    }

    @Test
    @SuppressWarnings("unchecked")
    void completeCustomerUdhaarSearchCoversPagesPhoneHonorificsAmbiguityIsolationAndGeminiTools() throws Exception {
        // Seed 60 extra customers (> default page size 50), including 15 ambiguous "Agarwal" accounts + late customer
        for (int i = 1; i <= 45; i++) {
            createCustomer(
                DEMO_STORE_ID,
                String.format("Bulk Customer %02d", i),
                String.format("Bulk Shop %02d", i),
                String.format("+91 90000 %05d", i),
                new BigDecimal("1000.00").add(BigDecimal.valueOf(i))
            );
        }
        for (int i = 1; i <= 15; i++) {
            createCustomer(
                DEMO_STORE_ID,
                String.format("Agarwal Brother %02d", i),
                String.format("Agarwal Mart %02d", i),
                String.format("+91 97777 %05d", 100 + i),
                BigDecimal.valueOf(10L * i)
            );
        }
        CustomerEntity lateCustomer = createCustomer(
            DEMO_STORE_ID,
            "Zonal Late Customer",
            "Zonal General Store",
            "+91 99887 76655",
            new BigDecimal("250.00")
        );
        // Add 15 ledger entries for lateCustomer so ledger pagination (>12) is exercised too
        for (int i = 1; i <= 15; i++) {
            UdhaarLedgerEntryEntity entry = new UdhaarLedgerEntryEntity();
            entry.setStoreId(DEMO_STORE_ID);
            entry.setCustomerId(lateCustomer.getId());
            entry.setEntryType("CREDIT");
            entry.setAmountInr(new BigDecimal("10.00"));
            entry.setBalanceAfterInr(BigDecimal.valueOf(10L * i));
            entry.setPaymentMode("UDHAAR");
            entry.setNote("Late cust entry #" + i);
            ledgerRepository.save(entry);
        }
        ledgerRepository.flush();

        // Store B isolation customer sharing identical name & phone
        StoreEntity storeB = new StoreEntity();
        storeB.setName("Other Store");
        storeB.setOwnerName("Other Owner");
        StoreEntity savedOtherStore = storeRepository.saveAndFlush(storeB);
        CustomerEntity isolatedCustomer = createCustomer(
            savedOtherStore.getId(),
            "Zonal Late Customer",
            "Zonal Secret Store",
            "+91 99887 76655",
            new BigDecimal("999.00")
        );

        // 1. Pagination beyond default page 0 (totalElements > 50, page=1 returns remainder)
        performAuthed(get("/api/v1/customers").param("page", "1").param("size", "50"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalPages").value(2))
            .andExpect(jsonPath("$.content").isNotEmpty());

        // 2. Partial name & store isolation on late customer beyond page 0
        performAuthed(get("/api/v1/customers/search").param("q", "zonal late"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(lateCustomer.getId().toString()));

        // 3. Phone variations: spaced, 10-digit unspaced, leading 0, trailing digits
        for (String phoneQuery : List.of("9988776655", "09988776655", "99887 76655", "76655")) {
            performAuthed(get("/api/v1/customers/search").param("q", phoneQuery))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(lateCustomer.getId().toString()));
        }

        // 4. Honorifics and spelling equivalents ("Sharma ji", "Sarma stores", "Varma dairy", "Patel bhai")
        performAuthed(get("/api/v1/customers/search").param("q", "Sharma ji"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Ramesh Sharma"));

        performAuthed(get("/api/v1/customers/search").param("q", "Sarma store"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Ramesh Sharma"));

        performAuthed(get("/api/v1/customers/search").param("q", "Varma dairy"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Suresh Verma"));

        performAuthed(get("/api/v1/customers/search").param("q", "Patel bhai"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Karan Patel"));

        // 5. Cross-store balance/ledger access is blocked (404 store isolation)
        performAuthed(get("/api/v1/customers/{id}/balance", isolatedCustomer.getId()))
            .andExpect(status().isNotFound());

        // 6. Multiple matches preserve ambiguity (REST returns all 15; Gemini tool reports true total 15 + paginates cleanly without leaking full PII)
        performAuthed(get("/api/v1/customers/search").param("q", "Agarwal"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(15));

        ToolExecutionOutcome agarwalPage0 = voiceToolExecutor.execute(
            OWNER_CTX, "search_customers", Map.of("query", "Agarwal"), null, "hinglish"
        );
        assertThat(agarwalPage0.succeeded()).isTrue();
        assertThat(agarwalPage0.toolResponsePayload())
            .containsEntry("matchCount", 15)
            .containsEntry("returnedCount", 12)
            .containsEntry("hasMore", true)
            .containsEntry("nextOffset", 12)
            .containsEntry("multipleMatches", true)
            .containsEntry("requiresClarification", true);
        List<Map<String, Object>> page0Matches = (List<Map<String, Object>>) agarwalPage0.toolResponsePayload().get("matches");
        assertThat(page0Matches).hasSize(12);
        assertThat(page0Matches.get(0)).doesNotContainKeys("phone", "creditLimitInr");

        ToolExecutionOutcome agarwalPage1 = voiceToolExecutor.execute(
            OWNER_CTX, "search_customers", Map.of("query", "Agarwal", "offset", 12), null, "hinglish"
        );
        assertThat(agarwalPage1.toolResponsePayload())
            .containsEntry("matchCount", 15)
            .containsEntry("returnedCount", 3)
            .containsEntry("hasMore", false);

        // Voice draft must refuse to guess ambiguous customer and return candidate choices
        ToolExecutionOutcome ambiguousSale = voiceToolExecutor.execute(
            OWNER_CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "SALE",
                "rawTranscript", "Agarwal ke Udhaar mein",
                "paymentMode", "UDHAAR",
                "customerLabel", "Agarwal",
                "items", List.of(Map.of("query", "Amul Milk", "quantity", 1))
            ),
            null,
            "hinglish"
        );
        assertThat(ambiguousSale.succeeded()).isFalse();
        assertThat(ambiguousSale.toolResponsePayload())
            .containsEntry("status", "CUSTOMER_CLARIFICATION_REQUIRED")
            .containsEntry("matchCount", 15);

        // 7. Gemini on-demand lookup finds customer beyond initial directory + balance & paginated ledger
        ToolExecutionOutcome voiceZonal = voiceToolExecutor.execute(
            OWNER_CTX, "search_customers", Map.of("query", "09988776655"), null, "hinglish"
        );
        assertThat(voiceZonal.succeeded()).isTrue();
        assertThat(voiceZonal.toolResponsePayload())
            .containsEntry("matchCount", 1)
            .containsEntry("requiresClarification", false);

        ToolExecutionOutcome zonalBal = voiceToolExecutor.execute(
            OWNER_CTX, "get_customer_balance", Map.of("customerId", lateCustomer.getId().toString()), null, "hinglish"
        );
        assertThat(zonalBal.succeeded()).isTrue();
        assertThat(zonalBal.toolResponsePayload().get("currentBalanceInr").toString()).startsWith("250");

        ToolExecutionOutcome zonalLedgerPage0 = voiceToolExecutor.execute(
            OWNER_CTX, "get_customer_ledger", Map.of("customerId", lateCustomer.getId().toString(), "page", 0, "size", 10), null, "hinglish"
        );
        assertThat(zonalLedgerPage0.succeeded()).isTrue();
        assertThat(zonalLedgerPage0.toolResponsePayload())
            .containsEntry("totalElements", 15L)
            .containsEntry("hasMore", true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void completeProductCatalogSearchCoversPagesSkuAliasesHinglishOutOfStockVariantsIsolationAndGeminiTools() throws Exception {
        // Seed 60 products (> default page size 50), including 15 ambiguous "Parle" variants, zero-stock, low-stock, and Zonal item
        for (int i = 1; i <= 43; i++) {
            createProduct(
                DEMO_STORE_ID,
                String.format("SKU-CAT-%03d", i),
                String.format("Bulk Catalog Item %02d", i),
                "Groceries",
                "pkt",
                new BigDecimal("40.00"),
                20,
                5,
                List.of()
            );
        }
        for (int i = 1; i <= 15; i++) {
            createProduct(
                DEMO_STORE_ID,
                String.format("SKU-CAT-P%02d", i),
                String.format("Parle Biscuit Pack %02d", i),
                "Snacks",
                "pkt",
                BigDecimal.valueOf(10 + i),
                15,
                5,
                List.of("testalias-biskut")
            );
        }
        ProductEntity outOfStock = createProduct(
            DEMO_STORE_ID,
            "SKU-CAT-OOS",
            "Zebra Mirch Masala 100g",
            "Spices",
            "pkt",
            new BigDecimal("55.00"),
            0,
            5,
            List.of("testalias-lal-mirch")
        );
        ProductEntity lowStock = createProduct(
            DEMO_STORE_ID,
            "SKU-CAT-LOW",
            "Zonal Haldi Powder 200g",
            "Spices",
            "pkt",
            new BigDecimal("48.00"),
            2,
            10,
            List.of("testalias-turmeric")
        );

        // Other store isolation SKU
        StoreEntity storeB = new StoreEntity();
        storeB.setName("Other Store Prod");
        storeB.setOwnerName("Other Owner");
        StoreEntity savedOther = storeRepository.saveAndFlush(storeB);
        ProductEntity isolatedProduct = createProduct(
            savedOther.getId(),
            "SKU-CAT-OOS",
            "Zebra Mirch Secret StoreB",
            "Spices",
            "pkt",
            new BigDecimal("99.00"),
            10,
            2,
            List.of()
        );

        // 1. Pagination beyond default page 0
        performAuthed(get("/api/v1/products").param("page", "1").param("size", "50"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalPages").value(2))
            .andExpect(jsonPath("$.content").isNotEmpty());

        // 2. Partial name & SKU search finds items beyond initial page
        performAuthed(get("/api/v1/products/search").param("q", "SKU-CAT-LOW"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchCount").value(1))
            .andExpect(jsonPath("$.matches[0].id").value(lowStock.getId().toString()))
            .andExpect(jsonPath("$.matches[0].lowStock").value(true));

        // 3 & 5. Alias search ("testalias-lal-mirch") finds out-of-stock item (stockQty = 0)
        performAuthed(get("/api/v1/products/search").param("q", "testalias-lal-mirch"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchCount").value(1))
            .andExpect(jsonPath("$.matches[0].id").value(outOfStock.getId().toString()))
            .andExpect(jsonPath("$.matches[0].stockQty").value(0));

        // 4. Hinglish + ambiguity across all 16 Parle variants (15 test packs + seeded Parle-G Gold Biscuits)
        performAuthed(get("/api/v1/products/search").param("q", "Parle biskut"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchCount").value(16))
            .andExpect(jsonPath("$.requiresClarification").value(true));

        ToolExecutionOutcome parlePage0 = voiceToolExecutor.execute(
            OWNER_CTX, "search_products", Map.of("query", "Parle biskut"), null, "hinglish"
        );
        assertThat(parlePage0.succeeded()).isTrue();
        assertThat(parlePage0.toolResponsePayload())
            .containsEntry("matchCount", 16)
            .containsEntry("returnedCount", 12)
            .containsEntry("hasMore", true)
            .containsEntry("nextOffset", 12)
            .containsEntry("requiresClarification", true);

        ToolExecutionOutcome parlePage1 = voiceToolExecutor.execute(
            OWNER_CTX, "search_products", Map.of("query", "Parle biskut", "offset", 12), null, "hinglish"
        );
        assertThat(parlePage1.toolResponsePayload())
            .containsEntry("matchCount", 16)
            .containsEntry("returnedCount", 4)
            .containsEntry("hasMore", false);

        // 6. Store isolation on search and stock lookup
        performAuthed(get("/api/v1/products/search").param("q", "Secret StoreB"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchCount").value(0));
        performAuthed(get("/api/v1/products/{id}/stock", isolatedProduct.getId()))
            .andExpect(status().isNotFound());

        // 7. Gemini search finds out-of-stock / late-catalog product & get_product_stock returns authoritative 0 stock
        ToolExecutionOutcome voiceZebra = voiceToolExecutor.execute(
            OWNER_CTX, "search_products", Map.of("query", "Zebra Mirch"), null, "hinglish"
        );
        assertThat(voiceZebra.succeeded()).isTrue();
        assertThat(voiceZebra.toolResponsePayload())
            .containsEntry("matchCount", 1)
            .containsEntry("requiresClarification", false);
        List<Map<String, Object>> zebraMatches = (List<Map<String, Object>>) voiceZebra.toolResponsePayload().get("matches");
        assertThat(zebraMatches).hasSize(1);
        assertThat(zebraMatches.get(0)).containsEntry("sku", "SKU-CAT-OOS").containsEntry("stockQty", 0);

        ToolExecutionOutcome stockZero = voiceToolExecutor.execute(
            OWNER_CTX, "get_product_stock", Map.of("productId", outOfStock.getId().toString()), null, "hinglish"
        );
        assertThat(stockZero.succeeded()).isTrue();
        assertThat(stockZero.toolResponsePayload())
            .containsEntry("stockQty", 0)
            .containsEntry("lowStock", true);
    }

    private CustomerEntity createCustomer(
        UUID storeId,
        String name,
        String shopName,
        String phone,
        BigDecimal balance
    ) {
        CustomerEntity customer = new CustomerEntity();
        customer.setStoreId(storeId);
        customer.setName(name);
        customer.setShopName(shopName);
        customer.setPhone(phone);
        customer.setCreditLimitInr(new BigDecimal("5000.00"));
        customer.setCurrentBalanceInr(balance);
        return customerRepository.saveAndFlush(customer);
    }

    private ProductEntity createProduct(
        UUID storeId,
        String sku,
        String name,
        String category,
        String unitLabel,
        BigDecimal price,
        int stockQty,
        int reorderLevel,
        List<String> aliases
    ) {
        ProductEntity product = new ProductEntity();
        product.setStoreId(storeId);
        product.setSku(sku);
        product.setName(name);
        product.setCategory(category);
        product.setUnitLabel(unitLabel);
        product.setUnitPriceInr(price);
        product.setStockQty(stockQty);
        product.setReorderLevel(reorderLevel);
        ProductEntity saved = productRepository.saveAndFlush(product);

        for (String alias : aliases) {
            ProductAliasEntity pa = new ProductAliasEntity();
            pa.setStoreId(storeId);
            pa.setProductId(saved.getId());
            pa.setAlias(alias);
            productAliasRepository.save(pa);
        }
        productAliasRepository.flush();
        return saved;
    }
}
