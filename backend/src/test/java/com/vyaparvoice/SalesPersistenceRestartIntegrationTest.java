package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;

import com.vyaparvoice.sales.SaleDtos.CancelSaleRequest;
import com.vyaparvoice.sales.SaleDtos.CancelSaleResponse;
import com.vyaparvoice.sales.SaleDtos.CreateSaleRequest;
import com.vyaparvoice.sales.SaleDtos.SaleItemRequest;
import com.vyaparvoice.sales.SaleDtos.SaleResponse;
import com.vyaparvoice.sales.SaleDtos.SaleSummaryResponse;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Verifies real end-to-end PostgreSQL persistence across full Spring Boot application context restarts
 * using the isolated test database (vyaparvoice_test).
 */
class SalesPersistenceRestartIntegrationTest {

    private static final UUID DEMO_STORE_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PRODUCT_MILK_ID = UUID.fromString("bbbb1004-1111-1111-1111-111111111111");
    private static final UUID PRODUCT_MAGGI_70G_ID = UUID.fromString("bbbb1005-1111-1111-1111-111111111111");
    private static final UUID CUSTOMER_SHARMA_ID = UUID.fromString("cccc1001-1111-1111-1111-111111111111");

    private ConfigurableApplicationContext activeContext;

    @BeforeEach
    void resetIsolatedTestDatabaseBeforeRun() {
        try (ConfigurableApplicationContext ctx = startServerContext()) {
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            TestDatabaseInitializer.assertIsolatedTestDatabase(jdbc);
            cleanupTestRows(jdbc);
        }
    }

    @AfterEach
    void cleanupAfterTest() {
        if (activeContext != null && activeContext.isActive()) {
            JdbcTemplate jdbc = activeContext.getBean(JdbcTemplate.class);
            TestDatabaseInitializer.assertIsolatedTestDatabase(jdbc);
            cleanupTestRows(jdbc);
            activeContext.close();
            activeContext = null;
        }
    }

    @Test
    void completedAndCancelledSalesAndSummaryPersistAcrossFullApplicationRestartAndNewSalesUpdateTotals() {
        SaleSummaryResponse summaryBeforeRestart;
        String cancelledBillNumber;

        // 1. Start Application Context #1, record CASH + UPI + UDHAAR + CANCELLED sales
        activeContext = startServerContext();
        String baseUrl1 = "http://localhost:" + activeContext.getEnvironment().getProperty("local.server.port");
        String accessToken = loginDemoStore(baseUrl1);
        TestRestTemplate rest1 = authenticatedRestTemplate(accessToken);

        JdbcTemplate jdbc1 = activeContext.getBean(JdbcTemplate.class);
        TestDatabaseInitializer.assertIsolatedTestDatabase(jdbc1);
        String dbName1 = jdbc1.queryForObject("SELECT current_database()", String.class);
        assertThat(dbName1).endsWith("_test");

        // Cash sale: 2x Maggi Masala 70g = Rs 28
        SaleResponse cashSale = postSale(
            rest1,
            baseUrl1,
            new CreateSaleRequest(null, "Walk-in Cash", "CASH", "QUICK_BILL", "restart-cash-1",
                List.of(new SaleItemRequest(PRODUCT_MAGGI_70G_ID, null, 2)))
        );
        assertThat(cashSale.status()).isEqualTo("COMPLETED");

        // UPI sale: 1x Amul Taaza Milk 500ml = Rs 27
        SaleResponse upiSale = postSale(
            rest1,
            baseUrl1,
            new CreateSaleRequest(null, "Walk-in UPI", "UPI", "POS", "restart-upi-1",
                List.of(new SaleItemRequest(PRODUCT_MILK_ID, null, 1)))
        );
        assertThat(upiSale.status()).isEqualTo("COMPLETED");

        // Udhaar credit sale: 2x Amul Taaza Milk 500ml = Rs 54
        SaleResponse udhaarSale = postSale(
            rest1,
            baseUrl1,
            new CreateSaleRequest(CUSTOMER_SHARMA_ID, null, "UDHAAR", "VOICE", "restart-udhaar-1",
                List.of(new SaleItemRequest(PRODUCT_MILK_ID, null, 2)))
        );
        assertThat(udhaarSale.status()).isEqualTo("COMPLETED");

        // Cancelled sale: 3x Maggi Masala 70g = Rs 42, then cancelled
        SaleResponse toCancelSale = postSale(
            rest1,
            baseUrl1,
            new CreateSaleRequest(null, "Cancelled Walk-in", "UPI", "QUICK_BILL", "restart-cancel-src-1",
                List.of(new SaleItemRequest(PRODUCT_MAGGI_70G_ID, null, 3)))
        );
        cancelledBillNumber = toCancelSale.billNumber();
        ResponseEntity<CancelSaleResponse> cancelRes = rest1.postForEntity(
            baseUrl1 + "/api/v1/sales/" + toCancelSale.id() + "/cancel",
            new HttpEntity<>(new CancelSaleRequest("Customer changed order", "restart-cancel-act-1"), new HttpHeaders()),
            CancelSaleResponse.class
        );
        assertThat(cancelRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelRes.getBody()).isNotNull();
        assertThat(cancelRes.getBody().sale().status()).isEqualTo("CANCELLED");

        summaryBeforeRestart = rest1.getForObject(baseUrl1 + "/api/v1/sales/summary", SaleSummaryResponse.class);
        assertThat(summaryBeforeRestart).isNotNull();
        assertThat(summaryBeforeRestart.completedSalesCount()).isEqualTo(3);
        assertThat(summaryBeforeRestart.completedSalesTotalInr()).isEqualByComparingTo("109.00");
        assertThat(summaryBeforeRestart.cashCompletedTotalInr()).isEqualByComparingTo("28.00");
        assertThat(summaryBeforeRestart.upiCompletedTotalInr()).isEqualByComparingTo("27.00");
        assertThat(summaryBeforeRestart.udhaarCompletedTotalInr()).isEqualByComparingTo("54.00");
        assertThat(summaryBeforeRestart.cancelledSalesCount()).isEqualTo(1);
        assertThat(summaryBeforeRestart.cancelledSalesTotalInr()).isEqualByComparingTo("42.00");

        Long totalRowsBeforeRestart = jdbc1.queryForObject("SELECT count(*) FROM sales WHERE store_id = ?", Long.class, DEMO_STORE_ID);
        assertThat(totalRowsBeforeRestart).isEqualTo(4L);

        // Shut down Application Context #1 completely (simulating full backend stop)
        activeContext.close();
        activeContext = null;

        // 2. Boot a fresh Application Context #2 against the same database (including Flyway startup checks)
        activeContext = startServerContext();
        String baseUrl2 = "http://localhost:" + activeContext.getEnvironment().getProperty("local.server.port");
        TestRestTemplate rest2 = authenticatedRestTemplate(accessToken);
        JdbcTemplate jdbc2 = activeContext.getBean(JdbcTemplate.class);
        assertThat(jdbc2.queryForObject("SELECT current_database()", String.class)).isEqualTo(dbName1);

        // Startup must not erase existing rows
        Long totalRowsAfterRestart = jdbc2.queryForObject("SELECT count(*) FROM sales WHERE store_id = ?", Long.class, DEMO_STORE_ID);
        assertThat(totalRowsAfterRestart).isEqualTo(4L);

        // Authoritative summary endpoint must match pre-restart totals identically
        SaleSummaryResponse summaryAfterRestart = rest2.getForObject(baseUrl2 + "/api/v1/sales/summary", SaleSummaryResponse.class);
        assertThat(summaryAfterRestart).isNotNull();
        assertThat(summaryAfterRestart.completedSalesCount()).isEqualTo(summaryBeforeRestart.completedSalesCount());
        assertThat(summaryAfterRestart.completedSalesTotalInr()).isEqualByComparingTo(summaryBeforeRestart.completedSalesTotalInr());
        assertThat(summaryAfterRestart.upiCompletedTotalInr()).isEqualByComparingTo(summaryBeforeRestart.upiCompletedTotalInr());
        assertThat(summaryAfterRestart.cashCompletedTotalInr()).isEqualByComparingTo(summaryBeforeRestart.cashCompletedTotalInr());
        assertThat(summaryAfterRestart.udhaarCompletedTotalInr()).isEqualByComparingTo(summaryBeforeRestart.udhaarCompletedTotalInr());
        assertThat(summaryAfterRestart.moneyCollectedTotalInr()).isEqualByComparingTo(summaryBeforeRestart.moneyCollectedTotalInr());
        assertThat(summaryAfterRestart.outstandingUdhaarTotalInr()).isEqualByComparingTo(summaryBeforeRestart.outstandingUdhaarTotalInr());
        assertThat(summaryAfterRestart.cancelledSalesCount()).isEqualTo(1);
        assertThat(summaryAfterRestart.cancelledSalesTotalInr()).isEqualByComparingTo("42.00");

        // Cancelled sale remains in sales history even after restart
        @SuppressWarnings("unchecked")
        Map<String, Object> salesPage = rest2.getForObject(baseUrl2 + "/api/v1/sales?page=0&size=20", Map.class);
        assertThat(salesPage).isNotNull();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> content = (List<Map<String, Object>>) salesPage.get("content");
        assertThat(content).hasSize(4);
        assertThat(content)
            .anyMatch(row -> cancelledBillNumber.equals(row.get("billNumber")) && "CANCELLED".equals(row.get("status")));

        // 3. New completed sale after restart updates summary accurately
        SaleResponse postRestartSale = postSale(
            rest2,
            baseUrl2,
            new CreateSaleRequest(null, "After Restart Customer", "CASH", "QUICK_BILL", "restart-post-cash-2",
                List.of(new SaleItemRequest(PRODUCT_MAGGI_70G_ID, null, 1)))
        );
        assertThat(postRestartSale.status()).isEqualTo("COMPLETED");

        SaleSummaryResponse updatedSummary = rest2.getForObject(baseUrl2 + "/api/v1/sales/summary", SaleSummaryResponse.class);
        assertThat(updatedSummary).isNotNull();
        assertThat(updatedSummary.completedSalesCount()).isEqualTo(4);
        assertThat(updatedSummary.completedSalesTotalInr()).isEqualByComparingTo("123.00");
        assertThat(updatedSummary.cashCompletedTotalInr()).isEqualByComparingTo("42.00");
        assertThat(updatedSummary.cancelledSalesCount()).isEqualTo(1);

        // 4. Backdate postRestartSale by 3 days -> scope=TODAY excludes it while scope=TOTAL includes it
        jdbc2.update("UPDATE sales SET created_at = NOW() - INTERVAL '3 days' WHERE id = ?", postRestartSale.id());
        SaleSummaryResponse todaySummary = rest2.getForObject(
            baseUrl2 + "/api/v1/sales/summary?scope=TODAY&tz=Asia/Kolkata",
            SaleSummaryResponse.class
        );
        SaleSummaryResponse allTimeSummary = rest2.getForObject(
            baseUrl2 + "/api/v1/sales/summary?scope=TOTAL",
            SaleSummaryResponse.class
        );
        assertThat(todaySummary).isNotNull();
        assertThat(todaySummary.completedSalesCount()).isEqualTo(3);
        assertThat(todaySummary.completedSalesTotalInr()).isEqualByComparingTo("109.00");
        assertThat(allTimeSummary).isNotNull();
        assertThat(allTimeSummary.completedSalesCount()).isEqualTo(4);
        assertThat(allTimeSummary.completedSalesTotalInr()).isEqualByComparingTo("123.00");

        cleanupTestRows(jdbc2);
        activeContext.close();
        activeContext = null;
    }

    private ConfigurableApplicationContext startServerContext() {
        return new SpringApplicationBuilder(VyaparVoiceApplication.class)
            .web(WebApplicationType.SERVLET)
            .properties("server.port=0")
            .run();
    }

    private String loginDemoStore(String baseUrl) {
        TestRestTemplate raw = new TestRestTemplate();
        @SuppressWarnings("unchecked")
        ResponseEntity<Map> loginRes = raw.postForEntity(
            baseUrl + "/api/v1/auth/login",
            Map.of("email", "demo@guptakirana.in", "password", "test-demo-store-password-123"),
            Map.class
        );
        assertThat(loginRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(loginRes.getBody()).isNotNull();
        return String.valueOf(loginRes.getBody().get("accessToken"));
    }

    private TestRestTemplate authenticatedRestTemplate(String accessToken) {
        TestRestTemplate template = new TestRestTemplate();
        template.getRestTemplate().getInterceptors().add((request, body, execution) -> {
            request.getHeaders().setBearerAuth(accessToken);
            request.getHeaders().set("X-Store-Id", DEMO_STORE_ID.toString());
            return execution.execute(request, body);
        });
        return template;
    }

    private SaleResponse postSale(TestRestTemplate rest, String baseUrl, CreateSaleRequest req) {
        ResponseEntity<SaleResponse> response = rest.postForEntity(baseUrl + "/api/v1/sales", req, SaleResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    private void cleanupTestRows(JdbcTemplate jdbc) {
        TestDatabaseInitializer.assertIsolatedTestDatabase(jdbc);
        jdbc.update("DELETE FROM activity_logs WHERE store_id = ?", DEMO_STORE_ID);
        jdbc.update("DELETE FROM approval_requests WHERE store_id = ?", DEMO_STORE_ID);
        jdbc.update(
            "DELETE FROM udhaar_ledger_entries WHERE store_id = ? AND id NOT IN (?, ?, ?)",
            DEMO_STORE_ID,
            UUID.fromString("dddd1001-1111-1111-1111-111111111111"),
            UUID.fromString("dddd1002-1111-1111-1111-111111111111"),
            UUID.fromString("dddd1003-1111-1111-1111-111111111111")
        );
        jdbc.update("DELETE FROM sale_items WHERE store_id = ?", DEMO_STORE_ID);
        jdbc.update("DELETE FROM sales WHERE store_id = ?", DEMO_STORE_ID);
        jdbc.update("UPDATE products SET stock_qty = 28 WHERE id = ?", PRODUCT_MILK_ID);
        jdbc.update("UPDATE products SET stock_qty = 36 WHERE id = ?", PRODUCT_MAGGI_70G_ID);
        jdbc.update("UPDATE customers SET current_balance_inr = 1200.00 WHERE id = ?", CUSTOMER_SHARMA_ID);
    }
}
