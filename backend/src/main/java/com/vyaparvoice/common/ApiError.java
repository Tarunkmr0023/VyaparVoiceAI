package com.vyaparvoice.common;

import java.time.Instant;
import java.util.Map;

public record ApiError(
    String errorCode,
    String message,
    Map<String, String> details,
    String correlationId,
    Instant timestamp
) {
}
