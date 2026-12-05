package com.vyaparvoice.common;

public class TooManyRequestsException extends RuntimeException {

    private final String errorCode;

    public TooManyRequestsException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
