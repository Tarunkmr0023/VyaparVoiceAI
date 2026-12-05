package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;

import com.vyaparvoice.product.ProductEntity;
import com.vyaparvoice.product.ProductRepository;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import java.math.BigDecimal;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Phase1FoundationIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private Flyway flyway;

    @Autowired
    private StoreRepository storeRepository;

    @Autowired
    private ProductRepository productRepository;

    @Test
    void actuatorHealthEndpointReturnsUp() {
        ResponseEntity<Map> response = restTemplate.getForEntity("/actuator/health", Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("status")).isEqualTo("UP");
    }

    @Test
    void flywayMigrationsExecutedSuccessfully() {
        assertThat(flyway.info().applied()).isNotEmpty();
        assertThat(flyway.info().pending()).isEmpty();
    }

    @Test
    @Transactional
    void multiStoreEntitiesPersistWithStoreScope() {
        StoreEntity store = new StoreEntity();
        store.setName("Test Kirana Store");
        store.setOwnerName("Rajesh Gupta");
        store.setPreferredLanguage("hinglish");
        StoreEntity savedStore = storeRepository.saveAndFlush(store);

        ProductEntity product = new ProductEntity();
        product.setStoreId(savedStore.getId());
        product.setSku("SKU-TEST-01");
        product.setName("Aashirvaad Atta 10kg");
        product.setUnitLabel("bag");
        product.setUnitPriceInr(new BigDecimal("410.00"));
        product.setStockQty(10);
        product.setReorderLevel(5);
        ProductEntity savedProduct = productRepository.saveAndFlush(product);

        assertThat(savedProduct.getId()).isNotNull();
        assertThat(savedProduct.getStoreId()).isEqualTo(savedStore.getId());
        assertThat(productRepository.findByStoreIdOrderByNameAsc(savedStore.getId()))
            .hasSize(1);
    }
}
