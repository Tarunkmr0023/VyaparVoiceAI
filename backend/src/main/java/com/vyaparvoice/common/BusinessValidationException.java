package com.vyaparvoice.common;

import java.util.Collections;
import java.util.Map;

public class BusinessValidationException extends RuntimeException {

    private final String errorCode;
    private final Map<String, String> details;

    public BusinessValidationException(String errorCode, String message) {
        this(errorCode, message, Collections.emptyMap());
    }

    public BusinessValidationException(String errorCode, String message, Map<String, String> details) {
        super(message);
        this.errorCode = errorCode;
        this.details = details == null ? Collections.emptyMap() : details;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public Map<String, String> getDetails() {
        return details;
    }
}
