package com.vyaparvoice.common;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.util.StringUtils;

/**
 * Single source of truth for supported store and Gemini Live voice assistant languages.
 */
public final class SupportedLanguages {

    public record LanguageOption(String code, String label) {
    }

    private static final Map<String, String> LANGUAGES;
    private static final List<LanguageOption> OPTIONS;

    static {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("hinglish", "Hinglish");
        map.put("hi", "हिंदी (Hindi)");
        map.put("en", "English");
        map.put("pa", "ਪੰਜਾਬੀ (Punjabi)");
        map.put("gu", "ગુજરાતી (Gujarati)");
        map.put("mr", "मराठी (Marathi)");
        map.put("bn", "বাংলা (Bengali)");
        map.put("ta", "தமிழ் (Tamil)");
        map.put("te", "తెలుగు (Telugu)");
        map.put("kn", "ಕನ್ನಡ (Kannada)");
        map.put("ml", "മലയാളം (Malayalam)");
        LANGUAGES = Collections.unmodifiableMap(map);
        OPTIONS = map.entrySet().stream()
            .map(entry -> new LanguageOption(entry.getKey(), entry.getValue()))
            .toList();
    }

    private SupportedLanguages() {
    }

    public static List<LanguageOption> options() {
        return OPTIONS;
    }

    public static boolean isSupported(String code) {
        return StringUtils.hasText(code) && LANGUAGES.containsKey(code.trim().toLowerCase(Locale.ROOT));
    }

    public static String normalizeOrDefault(String code) {
        if (!StringUtils.hasText(code)) {
            return "hinglish";
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        return LANGUAGES.containsKey(normalized) ? normalized : "hinglish";
    }

    public static String displayName(String code) {
        if (!StringUtils.hasText(code)) {
            return LANGUAGES.get("hinglish");
        }
        return LANGUAGES.getOrDefault(code.trim().toLowerCase(Locale.ROOT), code.trim());
    }

    public static String codesCsv() {
        return String.join(", ", LANGUAGES.keySet());
    }

    public static String pipeDelimitedCodes() {
        return String.join("|", LANGUAGES.keySet());
    }
}
