package com.vyaparvoice.common;

import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

@ConfigurationProperties(prefix = "app.cors")
public class AppCorsProperties {

    private List<String> allowedOrigins = new ArrayList<>(List.of("http://localhost:5173"));
    private List<String> allowedMethods = new ArrayList<>(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    private List<String> allowedHeaders = new ArrayList<>(
        List.of("Authorization", "Content-Type", "Idempotency-Key", "X-Correlation-Id", "X-Store-Id")
    );
    private List<String> exposedHeaders = new ArrayList<>(List.of("X-Correlation-Id"));
    private boolean allowCredentials = true;
    private long maxAgeSeconds = 3600L;

    @PostConstruct
    public void validateConfiguration() {
        List<String> origins = normalizedAllowedOrigins();
        if (origins.isEmpty()) {
            throw new IllegalStateException("app.cors.allowed-origins must contain at least one explicit origin.");
        }
        if (allowCredentials && origins.stream().anyMatch(origin -> origin.contains("*"))) {
            throw new IllegalStateException(
                "Wildcard '*' origins are forbidden when app.cors.allow-credentials is enabled."
            );
        }
        if (maxAgeSeconds < 0) {
            throw new IllegalStateException("app.cors.max-age-seconds cannot be negative.");
        }
    }

    public List<String> normalizedAllowedOrigins() {
        return allowedOrigins == null
            ? List.of()
            : allowedOrigins.stream()
                .filter(StringUtils::hasText)
                .map(origin -> origin.trim().replaceAll("/+$", ""))
                .distinct()
                .toList();
    }

    public List<String> normalizedAllowedMethods() {
        return normalizeTokens(allowedMethods);
    }

    public List<String> normalizedAllowedHeaders() {
        return normalizeTokens(allowedHeaders);
    }

    public List<String> normalizedExposedHeaders() {
        return normalizeTokens(exposedHeaders);
    }

    private static List<String> normalizeTokens(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
            .filter(StringUtils::hasText)
            .map(String::trim)
            .distinct()
            .toList();
    }

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins;
    }

    public List<String> getAllowedMethods() {
        return allowedMethods;
    }

    public void setAllowedMethods(List<String> allowedMethods) {
        this.allowedMethods = allowedMethods;
    }

    public List<String> getAllowedHeaders() {
        return allowedHeaders;
    }

    public void setAllowedHeaders(List<String> allowedHeaders) {
        this.allowedHeaders = allowedHeaders;
    }

    public List<String> getExposedHeaders() {
        return exposedHeaders;
    }

    public void setExposedHeaders(List<String> exposedHeaders) {
        this.exposedHeaders = exposedHeaders;
    }

    public boolean isAllowCredentials() {
        return allowCredentials;
    }

    public void setAllowCredentials(boolean allowCredentials) {
        this.allowCredentials = allowCredentials;
    }

    public long getMaxAgeSeconds() {
        return maxAgeSeconds;
    }

    public void setMaxAgeSeconds(long maxAgeSeconds) {
        this.maxAgeSeconds = maxAgeSeconds;
    }
}
