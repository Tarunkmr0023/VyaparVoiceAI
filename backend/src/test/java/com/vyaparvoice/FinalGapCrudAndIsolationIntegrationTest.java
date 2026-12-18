package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.security.JwtTokenService;
import com.vyaparvoice.store.StoreRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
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

@SpringBootTest
@AutoConfigureMockMvc
class FinalGapCrudAndIsolationIntegrationTest {

    private static final UUID DEMO_STORE_ID = AuthTestSupport.DEMO_STORE_ID;
    private static final UUID PRODUCT_ATTA_ID = UUID.fromString("bbbb1001-1111-1111-1111-111111111111");
    private static final UUID CUSTOMER_SHARMA_ID = UUID.fromString("cccc1001-1111-1111-1111-111111111111");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private StoreRepository storeRepository;

    @BeforeEach
    @AfterEach
    void cleanupTestDatabase() {
        TestDatabaseInitializer.assertIsolatedTestDatabase(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM activity_logs WHERE store_id = ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM product_aliases WHERE store_id = ? AND product_id IN (SELECT id FROM products WHERE store_id = ? AND sku LIKE 'SKU-GAP-%')", DEMO_STORE_ID, DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM products WHERE store_id = ? AND sku LIKE 'SKU-GAP-%'", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM customers WHERE store_id = ? AND name LIKE 'Gap Test%'", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM suppliers WHERE store_id = ? AND name LIKE 'Gap Supplier%'", DEMO_STORE_ID);
        jdbcTemplate.update("UPDATE customers SET name = 'Ramesh Sharma', shop_name = 'Sharma Stores', phone = '+91 98112 44019', credit_limit_inr = 5000.00, current_balance_inr = 1200.00 WHERE id = ?", CUSTOMER_SHARMA_ID);

        jdbcTemplate.update("DELETE FROM activity_logs WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM customers WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM product_aliases WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM products WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM suppliers WHERE store_id <> ?", DEMO_STORE_ID);
        jdbcTemplate.update("DELETE FROM stores WHERE id <> ?", DEMO_STORE_ID);
    }

    @Test
    void productUpdateOutOfStockFilterDuplicateSkuAndStoreIsolationWorkEndToEnd() throws Exception {
        JsonNode otherStore = registerStore("Other Store One", "Owner One", "other1@kirana.in", "PassWord#123");
        String otherStoreId = otherStore.get("store").get("id").asText();
        String otherToken = otherStore.get("accessToken").asText();

        // Create in-stock & zero-stock items in Demo Store, plus zero-stock item in Other Store
        MvcResult createInStockRes = mockMvc.perform(post("/api/v1/products")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "sku": "SKU-GAP-100",
                      "name": "Gap Besan 1kg",
                      "category": "Staples",
                      "unitLabel": "pkt",
                      "unitPriceInr": 95.00,
                      "stockQty": 10,
                      "reorderLevel": 4,
                      "aliases": ["besan", "gram flour"]
                    }
                    """))
            .andExpect(status().isCreated())
            .andReturn();
        String inStockId = objectMapper.readTree(createInStockRes.getResponse().getContentAsString()).get("id").asText();

        MvcResult createZeroRes = mockMvc.perform(post("/api/v1/products")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "sku": "SKU-GAP-000",
                      "name": "Gap Poha 500g",
                      "category": "Breakfast",
                      "unitLabel": "pkt",
                      "unitPriceInr": 42.00,
                      "stockQty": 0,
                      "reorderLevel": 5,
                      "aliases": ["poha"]
                    }
                    """))
            .andExpect(status().isCreated())
            .andReturn();
        String zeroStockId = objectMapper.readTree(createZeroRes.getResponse().getContentAsString()).get("id").asText();

        MvcResult otherZeroRes = mockMvc.perform(post("/api/v1/products")
                .header("Authorization", "Bearer " + otherToken)
                .header("X-Store-Id", otherStoreId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "sku": "SKU-GAP-100",
                      "name": "Other Store Zero Stock Item",
                      "category": "Grains",
                      "unitLabel": "kg",
                      "unitPriceInr": 70.00,
                      "stockQty": 0,
                      "reorderLevel": 3
                    }
                    """))
            .andExpect(status().isCreated())
            .andReturn();
        String otherProdId = objectMapper.readTree(otherZeroRes.getResponse().getContentAsString()).get("id").asText();

        // Update product details + aliases, trying to pass stockQty=999 must NEVER mutate stockQty
        mockMvc.perform(put("/api/v1/products/{id}", inStockId)
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "sku": "SKU-GAP-100-REV",
                      "name": "Gap Fine Besan 1kg",
                      "category": "Flours",
                      "unitLabel": "bag",
                      "unitPriceInr": 102.50,
                      "reorderLevel": 6,
                      "stockQty": 999,
                      "aliases": ["besan", "chana flour"]
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sku").value("SKU-GAP-100-REV"))
            .andExpect(jsonPath("$.name").value("Gap Fine Besan 1kg"))
            .andExpect(jsonPath("$.stockQty").value(10))
            .andExpect(jsonPath("$.unitPriceInr").value(102.50))
            .andExpect(jsonPath("$.aliases.length()").value(2));

        // Update without aliases field preserves existing aliases intact
        mockMvc.perform(put("/api/v1/products/{id}", inStockId)
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "sku": "SKU-GAP-100-REV",
                      "name": "Gap Fine Besan 1kg Updated",
                      "category": "Flours",
                      "unitLabel": "bag",
                      "unitPriceInr": 105.00,
                      "reorderLevel": 6
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.aliases.length()").value(2))
            .andExpect(jsonPath("$.stockQty").value(10));

        // Duplicate SKU within Demo Store (colliding with zeroStockId's SKU-GAP-000) fails cleanly with 409
        mockMvc.perform(put("/api/v1/products/{id}", inStockId)
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "sku": "sku-gap-000",
                      "name": "Duplicate Attempt",
                      "unitLabel": "bag",
                      "unitPriceInr": 105.00,
                      "reorderLevel": 6
                    }
                    """))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("DUPLICATE_SKU"));

        // Reusing same SKU across different store remains allowed
        mockMvc.perform(put("/api/v1/products/{id}", otherProdId)
                .header("Authorization", "Bearer " + otherToken)
                .header("X-Store-Id", otherStoreId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "sku": "SKU-GAP-000",
                      "name": "Other Store Shared SKU",
                      "unitLabel": "kg",
                      "unitPriceInr": 75.00,
                      "reorderLevel": 3
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sku").value("SKU-GAP-000"));

        // Cross-store edit attempt returns 404
        mockMvc.perform(put("/api/v1/products/{id}", otherProdId)
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "sku": "HIJACK-SKU",
                      "name": "Hijack",
                      "unitLabel": "kg",
                      "unitPriceInr": 1.00,
                      "reorderLevel": 1
                    }
                    """))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("PRODUCT_NOT_FOUND"));

        // Out-of-stock endpoint returns Demo Store's zero-stock item ONLY (not low-stock Atta and not Other Store's zero-stock)
        MvcResult outRes = mockMvc.perform(get("/api/v1/products/out-of-stock")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository)))
            .andExpect(status().isOk())
            .andReturn();
        String outJson = outRes.getResponse().getContentAsString();
        assertThat(outJson).contains(zeroStockId);
        assertThat(outJson).doesNotContain(PRODUCT_ATTA_ID.toString());
        assertThat(outJson).doesNotContain(otherProdId);
    }

    @Test
    void customerCreateAndUpdatePreserveBalanceImmutableLedgerAndEnforceStoreIsolation() throws Exception {
        JsonNode otherStore = registerStore("Other Store Two", "Owner Two", "other2@kirana.in", "PassWord#123");
        String otherStoreId = otherStore.get("store").get("id").asText();
        String otherToken = otherStore.get("accessToken").asText();

        // Validation errors on blank name & negative credit limit
        mockMvc.perform(post("/api/v1/customers")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name": "  ", "creditLimitInr": 1000}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        mockMvc.perform(post("/api/v1/customers")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name": "Gap Test Bad", "creditLimitInr": -50}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        // Invalid phone formats (+91 prefix, <10 digits, >10 digits, spaces) must fail validation on create
        for (String badPhone : List.of("+91 90000 11223", "+919000011223", "90000 11223", "900001122", "90000112230", "09000011223")) {
            mockMvc.perform(post("/api/v1/customers")
                    .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"name": "Bad Phone Customer", "phone": "%s", "creditLimitInr": 1000}
                        """.formatted(badPhone)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }

        // Create customer succeeds and starts at 0 balance (ignoring attempted balance/storeId injection)
        MvcResult createdRes = mockMvc.perform(post("/api/v1/customers")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "storeId": "%s",
                      "name": "Gap Test Customer",
                      "shopName": "Gap Traders",
                      "phone": "9000011223",
                      "creditLimitInr": 6000.00,
                      "currentBalanceInr": 9999.00
                    }
                    """.formatted(otherStoreId)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.storeId").value(DEMO_STORE_ID.toString()))
            .andExpect(jsonPath("$.phone").value("9000011223"))
            .andExpect(jsonPath("$.currentBalanceInr").value(0.0))
            .andExpect(jsonPath("$.creditLimitInr").value(6000.00))
            .andReturn();
        UUID createdCustId = UUID.fromString(objectMapper.readTree(createdRes.getResponse().getContentAsString()).get("id").asText());
        assertThat(createdCustId).isNotNull();

        // Duplicate phone in same store fails with 409, but allowed in Other Store
        mockMvc.perform(post("/api/v1/customers")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name": "Gap Test Dup", "phone": "9000011223", "creditLimitInr": 2500}
                    """))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("DUPLICATE_CUSTOMER"));

        mockMvc.perform(post("/api/v1/customers")
                .header("Authorization", "Bearer " + otherToken)
                .header("X-Store-Id", otherStoreId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name": "Other Store Customer", "phone": "9000011223", "creditLimitInr": 2500}
                    """))
            .andExpect(status().isCreated());

        // Edit Sharma (currently 1200 balance + immutable ledger entries) must preserve balance & ledger intact
        Long ledgerCountBefore = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM udhaar_ledger_entries WHERE customer_id = ?",
            Long.class,
            CUSTOMER_SHARMA_ID
        );

        // Invalid phone on edit must fail validation
        mockMvc.perform(put("/api/v1/customers/{id}", CUSTOMER_SHARMA_ID)
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Ramesh Sharma Ji",
                      "shopName": "Sharma General Store",
                      "phone": "+91 98112 44019",
                      "creditLimitInr": 7500.00
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        mockMvc.perform(put("/api/v1/customers/{id}", CUSTOMER_SHARMA_ID)
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Ramesh Sharma Ji",
                      "shopName": "Sharma General Store",
                      "phone": "9811244019",
                      "creditLimitInr": 7500.00,
                      "currentBalanceInr": 0.00
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("Ramesh Sharma Ji"))
            .andExpect(jsonPath("$.phone").value("9811244019"))
            .andExpect(jsonPath("$.creditLimitInr").value(7500.00))
            .andExpect(jsonPath("$.currentBalanceInr").value(1200.00));

        Long ledgerCountAfter = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM udhaar_ledger_entries WHERE customer_id = ?",
            Long.class,
            CUSTOMER_SHARMA_ID
        );
        assertThat(ledgerCountAfter).isEqualTo(ledgerCountBefore);

        // Cross-store edit on Demo Store customer returns 404
        mockMvc.perform(put("/api/v1/customers/{id}", CUSTOMER_SHARMA_ID)
                .header("Authorization", "Bearer " + otherToken)
                .header("X-Store-Id", otherStoreId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name": "Cross Store Tamper", "creditLimitInr": 100.00}
                    """))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("CUSTOMER_NOT_FOUND"));
    }

    @Test
    void supplierCreationHandlesDuplicatesAndPreservesStoreIsolation() throws Exception {
        JsonNode otherStore = registerStore("Other Store Three", "Owner Three", "other3@kirana.in", "PassWord#123");
        String otherStoreId = otherStore.get("store").get("id").asText();
        String otherToken = otherStore.get("accessToken").asText();

        // Invalid supplier phone formats (+91 prefix, <10 digits, >10 digits) fail validation
        for (String badPhone : List.of("+91 98990 12345", "+919899012345", "989901234", "98990123456")) {
            mockMvc.perform(post("/api/v1/suppliers")
                    .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"name": "Bad Phone Supplier", "phone": "%s"}
                        """.formatted(badPhone)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }

        // Create supplier in Demo Store
        MvcResult createSupRes = mockMvc.perform(post("/api/v1/suppliers")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Gap Supplier Agencies",
                      "contactName": "Vikash Jain",
                      "phone": "9899012345",
                      "gstin": "07AAACG9999K1Z1",
                      "address": "Sadar Bazar, Delhi"
                    }
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("Gap Supplier Agencies"))
            .andExpect(jsonPath("$.phone").value("9899012345"))
            .andExpect(jsonPath("$.storeId").value(DEMO_STORE_ID.toString()))
            .andReturn();
        String demoSupId = objectMapper.readTree(createSupRes.getResponse().getContentAsString()).get("id").asText();

        // Duplicate name (case-insensitive) within same store returns clean 409 DUPLICATE_SUPPLIER
        MvcResult dupRes = mockMvc.perform(post("/api/v1/suppliers")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name": "gap supplier agencies"}
                    """))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("DUPLICATE_SUPPLIER"))
            .andReturn();
        assertThat(dupRes.getResponse().getContentAsString()).doesNotContain("uq_suppliers_store_name");

        // Same supplier name in Other Store succeeds cleanly
        MvcResult otherSupRes = mockMvc.perform(post("/api/v1/suppliers")
                .header("Authorization", "Bearer " + otherToken)
                .header("X-Store-Id", otherStoreId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name": "Gap Supplier Agencies"}
                    """))
            .andExpect(status().isCreated())
            .andReturn();
        String otherSupId = objectMapper.readTree(otherSupRes.getResponse().getContentAsString()).get("id").asText();

        // Cross-store supplier lookup returns 404
        mockMvc.perform(get("/api/v1/suppliers/{id}", demoSupId)
                .header("Authorization", "Bearer " + otherToken)
                .header("X-Store-Id", otherStoreId))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("SUPPLIER_NOT_FOUND"));
        assertThat(otherSupId).isNotEqualTo(demoSupId);

        // Supplier create rejects +91 prefix or non-10-digit phone numbers
        mockMvc.perform(post("/api/v1/suppliers")
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name": "Invalid Phone Supplier", "phone": "+919899012345"}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        // Update supplier details within own store succeeds with exact 10-digit phone
        mockMvc.perform(put("/api/v1/suppliers/{id}", demoSupId)
                .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Gap Supplier Agencies Updated",
                      "contactName": "Nitin Gupta",
                      "phone": "9811122233",
                      "gstin": "07aaacg9999k1z2",
                      "address": "Chandni Chowk, Delhi"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("Gap Supplier Agencies Updated"))
            .andExpect(jsonPath("$.contactName").value("Nitin Gupta"))
            .andExpect(jsonPath("$.phone").value("9811122233"))
            .andExpect(jsonPath("$.gstin").value("07AAACG9999K1Z2"))
            .andExpect(jsonPath("$.address").value("Chandni Chowk, Delhi"));

        // Supplier update rejects non-10-digit phones (under 10, over 10, or prefixed)
        for (String badPhone : List.of("+919811122233", "981112223", "98111222334")) {
            mockMvc.perform(put("/api/v1/suppliers/{id}", demoSupId)
                    .with(AuthTestSupport.demoStoreAuth(jwtTokenService, storeRepository))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"name": "Gap Supplier Agencies Updated", "phone": "%s"}
                        """.formatted(badPhone)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }

        // Cross-store supplier update returns 404 SUPPLIER_NOT_FOUND
        mockMvc.perform(put("/api/v1/suppliers/{id}", demoSupId)
                .header("Authorization", "Bearer " + otherToken)
                .header("X-Store-Id", otherStoreId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name": "Hijack Supplier", "phone": "9811122233"}
                    """))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("SUPPLIER_NOT_FOUND"));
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
}
