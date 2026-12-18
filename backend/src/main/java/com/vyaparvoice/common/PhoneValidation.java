package com.vyaparvoice.common;

import org.springframework.util.StringUtils;

/**
 * Shared 10-digit Indian mobile phone validation without country-code prefixes (+91 / 0).
 */
public final class PhoneValidation {

    public static final String OPTIONAL_TEN_DIGIT_REGEX = "^\\s*$|^\\s*[0-9]{10}\\s*$";
    public static final String INVALID_PHONE_MESSAGE =
        "Phone number must be exactly 10 digits without +91 or any prefix";

    private PhoneValidation() {
    }

    public static String normalizeOptionalTenDigit(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            return null;
        }
        String trimmed = rawPhone.trim();
        if (!trimmed.matches("^[0-9]{10}$")) {
            throw new BusinessValidationException("INVALID_PHONE_NUMBER", INVALID_PHONE_MESSAGE);
        }
        return trimmed;
    }

    public static boolean isValidOptionalTenDigit(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            return true;
        }
        return rawPhone.trim().matches("^[0-9]{10}$");
    }
}
