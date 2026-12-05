package com.vyaparvoice.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.common.UnauthorizedAccessException;
import com.vyaparvoice.store.StoreEntity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class JwtTokenService {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final AuthProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public JwtTokenService(AuthProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, Clock.systemUTC());
    }

    JwtTokenService(AuthProperties properties, ObjectMapper objectMapper, Clock clock) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public IssuedToken issueToken(StoreEntity store) {
        return issueToken(store, properties.getJwtTtlSeconds());
    }

    public IssuedToken issueToken(StoreEntity store, long ttlSeconds) {
        Instant issuedAt = clock.instant();
        Instant expiresAt = issuedAt.plusSeconds(Math.max(1, ttlSeconds));

        Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", properties.getJwtIssuer());
        payload.put("aud", properties.getJwtAudience());
        payload.put("sub", store.getId().toString());
        payload.put("email", store.getLoginEmail());
        payload.put("iat", issuedAt.getEpochSecond());
        payload.put("exp", expiresAt.getEpochSecond());
        payload.put("jti", UUID.randomUUID().toString());

        try {
            String encodedHeader = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(header));
            String encodedPayload = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(payload));
            String signingInput = encodedHeader + "." + encodedPayload;
            String signature = URL_ENCODER.encodeToString(sign(signingInput));
            return new IssuedToken(signingInput + "." + signature, expiresAt, ttlSeconds);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign authentication JWT", ex);
        }
    }

    public AuthenticatedStorePrincipal parseAndValidate(String token) {
        if (!StringUtils.hasText(token)) {
            throw new UnauthorizedAccessException("INVALID_TOKEN", "Missing bearer token");
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 3) {
            throw new UnauthorizedAccessException("INVALID_TOKEN", "Malformed bearer token");
        }

        String signingInput = parts[0] + "." + parts[1];
        byte[] expectedSig = sign(signingInput);
        byte[] actualSig;
        try {
            actualSig = URL_DECODER.decode(parts[2]);
        } catch (IllegalArgumentException ex) {
            throw new UnauthorizedAccessException("INVALID_TOKEN", "Malformed token signature");
        }

        if (!MessageDigest.isEqual(expectedSig, actualSig)) {
            throw new UnauthorizedAccessException("INVALID_TOKEN", "Invalid token signature");
        }

        Map<String, Object> header;
        Map<String, Object> claims;
        try {
            header = objectMapper.readValue(URL_DECODER.decode(parts[0]), MAP_TYPE);
            claims = objectMapper.readValue(URL_DECODER.decode(parts[1]), MAP_TYPE);
        } catch (Exception ex) {
            throw new UnauthorizedAccessException("INVALID_TOKEN", "Malformed JWT payload");
        }

        if (!"HS256".equals(header.get("alg"))) {
            throw new UnauthorizedAccessException("INVALID_TOKEN", "Unsupported JWT algorithm");
        }
        if (!properties.getJwtIssuer().equals(claims.get("iss"))
            || !properties.getJwtAudience().equals(claims.get("aud"))) {
            throw new UnauthorizedAccessException("INVALID_TOKEN", "Invalid JWT issuer or audience");
        }

        Object expObj = claims.get("exp");
        if (!(expObj instanceof Number expNum)) {
            throw new UnauthorizedAccessException("INVALID_TOKEN", "JWT missing expiry");
        }
        Instant expiresAt = Instant.ofEpochSecond(expNum.longValue());
        if (!expiresAt.isAfter(clock.instant())) {
            throw new UnauthorizedAccessException("TOKEN_EXPIRED", "Authentication token has expired");
        }

        Object subObj = claims.get("sub");
        if (!(subObj instanceof String subStr) || !StringUtils.hasText(subStr)) {
            throw new UnauthorizedAccessException("INVALID_TOKEN", "JWT missing store subject");
        }
        UUID storeId;
        try {
            storeId = UUID.fromString(subStr);
        } catch (IllegalArgumentException ex) {
            throw new UnauthorizedAccessException("INVALID_TOKEN", "Invalid store subject in token");
        }

        String email = claims.get("email") instanceof String str ? str : null;
        return new AuthenticatedStorePrincipal(storeId, email);
    }

    private byte[] sign(String signingInput) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            byte[] keyBytes = properties.getJwtSecret().trim().getBytes(StandardCharsets.UTF_8);
            mac.init(new SecretKeySpec(keyBytes, HMAC_ALG));
            return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC signing failure", ex);
        }
    }

    public record IssuedToken(String token, Instant expiresAt, long expiresInSeconds) {
    }
}
