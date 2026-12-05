package com.vyaparvoice.auth;

import com.vyaparvoice.security.AuthProperties;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Safely initializes login credentials for the existing Gupta Kirana demo store ONLY when
 * DEMO_STORE_PASSWORD is explicitly configured in the environment and the store has not yet been initialized.
 * Never overwrites existing credentials and never commits or hardcodes a default production password.
 */
@Component
public class DemoStoreCredentialInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoStoreCredentialInitializer.class);

    private final UUID defaultStoreId;
    private final AuthProperties authProperties;
    private final StoreRepository storeRepository;
    private final PasswordEncoder passwordEncoder;

    public DemoStoreCredentialInitializer(
        @Value("${vyaparvoice.store.default-id:11111111-1111-1111-1111-111111111111}") UUID defaultStoreId,
        AuthProperties authProperties,
        StoreRepository storeRepository,
        PasswordEncoder passwordEncoder
    ) {
        this.defaultStoreId = defaultStoreId;
        this.authProperties = authProperties;
        this.storeRepository = storeRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String rawPassword = authProperties.getDemoStorePassword();
        if (!StringUtils.hasText(rawPassword)) {
            return;
        }
        String trimmedPassword = rawPassword.trim();
        if (trimmedPassword.length() < 8 || trimmedPassword.toLowerCase(Locale.ROOT).startsWith("change_me")) {
            log.warn("Ignoring insecure DEMO_STORE_PASSWORD; demo store login remains disabled until a strong >=8-char password is provided.");
            return;
        }

        StoreEntity demoStore = storeRepository.findById(defaultStoreId).orElse(null);
        if (demoStore == null || StringUtils.hasText(demoStore.getPasswordHash())) {
            return;
        }

        String email = StringUtils.hasText(authProperties.getDemoStoreEmail())
            ? authProperties.getDemoStoreEmail().trim().toLowerCase(Locale.ROOT)
            : "demo@guptakirana.in";

        if (storeRepository.existsByLoginEmailIgnoreCase(email)) {
            log.warn("Cannot initialize demo store email {}: email is already assigned to another store.", email);
            return;
        }

        demoStore.setLoginEmail(email);
        demoStore.setPasswordHash(passwordEncoder.encode(trimmedPassword));
        storeRepository.save(demoStore);
        log.info("Initialized environment-configured login credentials for existing store {} ({}).", demoStore.getId(), email);
    }
}
