package com.vyaparvoice.security;

import com.vyaparvoice.common.TooManyRequestsException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

@Component
public class LoginRateLimiter {

    private static final int MAX_TRACKED_KEYS = 5000;
    private final AuthProperties properties;
    private final ConcurrentHashMap<String, AttemptWindow> windows = new ConcurrentHashMap<>();

    public LoginRateLimiter(AuthProperties properties) {
        this.properties = properties;
    }

    public void checkAllowed(String key) {
        Instant now = Instant.now();
        AttemptWindow window = windows.get(key);
        if (window == null) {
            return;
        }
        synchronized (window) {
            if (window.windowStart.plusSeconds(properties.getLoginRateLimitWindowSeconds()).isBefore(now)) {
                windows.remove(key);
                return;
            }
            if (window.failures >= properties.getLoginRateLimitMaxAttempts()) {
                throw new TooManyRequestsException(
                    "TOO_MANY_LOGIN_ATTEMPTS",
                    "Too many failed login attempts. Please wait a few minutes before retrying."
                );
            }
        }
    }

    public void recordFailure(String key) {
        if (windows.size() > MAX_TRACKED_KEYS) {
            Instant cutoff = Instant.now().minusSeconds(properties.getLoginRateLimitWindowSeconds());
            windows.entrySet().removeIf(e -> e.getValue().windowStart.isBefore(cutoff));
        }
        Instant now = Instant.now();
        AttemptWindow window = windows.computeIfAbsent(key, k -> new AttemptWindow(now));
        synchronized (window) {
            if (window.windowStart.plusSeconds(properties.getLoginRateLimitWindowSeconds()).isBefore(now)) {
                window.windowStart = now;
                window.failures = 1;
            } else {
                window.failures += 1;
            }
        }
    }

    public void reset(String key) {
        windows.remove(key);
    }

    private static final class AttemptWindow {
        Instant windowStart;
        int failures;

        AttemptWindow(Instant windowStart) {
            this.windowStart = windowStart;
            this.failures = 0;
        }
    }
}
