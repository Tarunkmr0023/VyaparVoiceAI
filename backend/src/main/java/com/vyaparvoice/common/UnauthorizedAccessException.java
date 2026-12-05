package com.vyaparvoice.common;

public class UnauthorizedAccessException extends RuntimeException {

    private final String errorCode;

    public UnauthorizedAccessException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
