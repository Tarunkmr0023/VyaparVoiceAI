package com.vyaparvoice.security;

import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

@ConfigurationProperties(prefix = "vyaparvoice.auth")
public class AuthProperties {

    private String jwtSecret = "";
    private String jwtIssuer = "vyaparvoice-ai";
    private String jwtAudience = "vyaparvoice-web";
    private long jwtTtlSeconds = 28800L;
    private long wsTicketTtlSeconds = 30L;
    private String demoStoreEmail = "demo@guptakirana.in";
    private String demoStorePassword = "";
    private int loginRateLimitMaxAttempts = 10;
    private long loginRateLimitWindowSeconds = 300L;
    private boolean allowTestSecret = false;

    @PostConstruct
    void validateConfiguration() {
        if (!StringUtils.hasText(jwtSecret)) {
            throw new IllegalStateException(
                "Missing JWT_SECRET configuration. Set JWT_SECRET environment variable (minimum 32 characters)."
            );
        }
        String trimmed = jwtSecret.trim();
        if (!allowTestSecret) {
            if (trimmed.getBytes(StandardCharsets.UTF_8).length < 32
                || trimmed.toLowerCase().startsWith("replace_with")
                || trimmed.toLowerCase().startsWith("change_me")) {
                throw new IllegalStateException(
                    "Insecure JWT_SECRET configuration. Provide a random secret of at least 32 characters."
                );
            }
        } else if (trimmed.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("Test JWT secret must be at least 32 bytes.");
        }
    }

    public String getJwtSecret() {
        return jwtSecret;
    }

    public void setJwtSecret(String jwtSecret) {
        this.jwtSecret = jwtSecret;
    }

    public String getJwtIssuer() {
        return jwtIssuer;
    }

    public void setJwtIssuer(String jwtIssuer) {
        this.jwtIssuer = jwtIssuer;
    }

    public String getJwtAudience() {
        return jwtAudience;
    }

    public void setJwtAudience(String jwtAudience) {
        this.jwtAudience = jwtAudience;
    }

    public long getJwtTtlSeconds() {
        return jwtTtlSeconds;
    }

    public void setJwtTtlSeconds(long jwtTtlSeconds) {
        this.jwtTtlSeconds = jwtTtlSeconds;
    }

    public long getWsTicketTtlSeconds() {
        return wsTicketTtlSeconds;
    }

    public void setWsTicketTtlSeconds(long wsTicketTtlSeconds) {
        this.wsTicketTtlSeconds = wsTicketTtlSeconds;
    }

    public String getDemoStoreEmail() {
        return demoStoreEmail;
    }

    public void setDemoStoreEmail(String demoStoreEmail) {
        this.demoStoreEmail = demoStoreEmail;
    }

    public String getDemoStorePassword() {
        return demoStorePassword;
    }

    public void setDemoStorePassword(String demoStorePassword) {
        this.demoStorePassword = demoStorePassword;
    }

    public int getLoginRateLimitMaxAttempts() {
        return loginRateLimitMaxAttempts;
    }

    public void setLoginRateLimitMaxAttempts(int loginRateLimitMaxAttempts) {
        this.loginRateLimitMaxAttempts = loginRateLimitMaxAttempts;
    }

    public long getLoginRateLimitWindowSeconds() {
        return loginRateLimitWindowSeconds;
    }

    public void setLoginRateLimitWindowSeconds(long loginRateLimitWindowSeconds) {
        this.loginRateLimitWindowSeconds = loginRateLimitWindowSeconds;
    }

    public boolean isAllowTestSecret() {
        return allowTestSecret;
    }

    public void setAllowTestSecret(boolean allowTestSecret) {
        this.allowTestSecret = allowTestSecret;
    }
}
