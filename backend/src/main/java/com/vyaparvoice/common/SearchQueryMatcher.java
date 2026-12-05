package com.vyaparvoice.common;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.util.StringUtils;

/**
 * Deterministic, multi-token, word-order-independent search normalization and relevance scorer
 * supporting partial token matching and controlled Kirana/Hinglish spelling variations without
 * noisy fuzzy false positives.
 */
public final class SearchQueryMatcher {

    private static final Map<String, Set<String>> SPELLING_EQUIVALENTS = buildSpellingEquivalents();
    private static final Set<String> HONORIFIC_FILLERS = Set.of(
        "ji", "sahab", "saheb", "bhai", "bhaiya", "sir", "madam", "uncle", "aunty"
    );

    private SearchQueryMatcher() {
    }

    public static String normalize(String input) {
        if (!StringUtils.hasText(input)) {
            return "";
        }
        return input.trim()
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^\\p{L}\\p{N}]+", " ")
            .trim();
    }

    public static List<String> tokenize(String input) {
        String normalized = normalize(input);
        if (normalized.isEmpty()) {
            return List.of();
        }
        String[] parts = normalized.split("\\s+");
        List<String> tokens = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (!part.isBlank()) {
                tokens.add(part);
            }
        }
        return tokens;
    }

    /**
     * Computes a relevance score (>= 1) only when EVERY query token matches at least one
     * primary or secondary field value (via exact word, prefix, or partial substring / alias spelling).
     * Returns 0 when any token fails to match.
     */
    public static int scoreMatch(String query, List<String> primaryFields, List<String> secondaryFields) {
        String normalizedQuery = normalize(query);
        List<String> rawTokens = tokenize(normalizedQuery);
        if (rawTokens.isEmpty()) {
            return 0;
        }
        List<String> queryTokens = stripHonorificFillers(rawTokens);

        List<CandidateField> candidates = new ArrayList<>();
        if (primaryFields != null) {
            for (String field : primaryFields) {
                CandidateField cf = toCandidateField(field, 2);
                if (cf != null) {
                    candidates.add(cf);
                }
            }
        }
        if (secondaryFields != null) {
            for (String field : secondaryFields) {
                CandidateField cf = toCandidateField(field, 1);
                if (cf != null) {
                    candidates.add(cf);
                }
            }
        }
        if (candidates.isEmpty()) {
            return 0;
        }

        int totalScore = 0;
        for (String qToken : queryTokens) {
            Set<String> variants = equivalentsOf(qToken);
            int bestTokenScore = 0;

            for (CandidateField candidate : candidates) {
                for (String variant : variants) {
                    int exactBonus = variant.equals(qToken) ? 0 : -5;
                    for (String candToken : candidate.tokens) {
                        int base = 0;
                        if (candToken.equals(variant)) {
                            base = 100;
                        } else if (candToken.startsWith(variant)) {
                            base = 70;
                        } else if (variant.length() >= 3 && candToken.contains(variant)) {
                            base = 40;
                        }
                        if (base > 0) {
                            bestTokenScore = Math.max(bestTokenScore, (base + exactBonus) * candidate.weight);
                        }
                    }
                    if (variant.length() >= 3 && candidate.compact.contains(variant)) {
                        bestTokenScore = Math.max(bestTokenScore, (30 + exactBonus) * candidate.weight);
                    }
                }
            }

            if (bestTokenScore <= 0) {
                return 0;
            }
            totalScore += bestTokenScore;
        }

        for (CandidateField candidate : candidates) {
            if (candidate.normalized.equals(normalizedQuery)) {
                totalScore += 500 * candidate.weight;
            } else if (candidate.normalized.startsWith(normalizedQuery)) {
                totalScore += 180 * candidate.weight;
            } else if (candidate.normalized.contains(normalizedQuery)) {
                totalScore += 110 * candidate.weight;
            }
        }

        return totalScore;
    }

    public static List<String> phoneCandidates(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            return List.of();
        }
        Set<String> candidates = new LinkedHashSet<>();
        candidates.add(rawPhone.trim());
        String digits = rawPhone.replaceAll("\\D+", "");
        if (!digits.isEmpty()) {
            candidates.add(digits);
            if (digits.length() > 10 && digits.startsWith("91")) {
                String local = digits.substring(digits.length() - 10);
                candidates.add(local);
                candidates.add("0" + local);
            } else if (digits.length() == 11 && digits.startsWith("0")) {
                String local = digits.substring(1);
                candidates.add(local);
                candidates.add("91" + local);
            } else if (digits.length() == 10) {
                candidates.add("91" + digits);
                candidates.add("0" + digits);
            }
        }
        return List.copyOf(candidates);
    }

    private static List<String> stripHonorificFillers(List<String> rawTokens) {
        if (rawTokens.size() <= 1) {
            return rawTokens;
        }
        List<String> filtered = new ArrayList<>(rawTokens.size());
        for (String token : rawTokens) {
            if (!HONORIFIC_FILLERS.contains(token)) {
                filtered.add(token);
            }
        }
        return filtered.isEmpty() ? rawTokens : filtered;
    }

    private static CandidateField toCandidateField(String raw, int weight) {
        String normalized = normalize(raw);
        if (normalized.isEmpty()) {
            return null;
        }
        List<String> tokens = Arrays.stream(normalized.split("\\s+"))
            .filter(t -> !t.isBlank())
            .toList();
        String compact = normalized.replace(" ", "");
        return new CandidateField(normalized, compact, tokens, weight);
    }

    private static Set<String> equivalentsOf(String token) {
        return SPELLING_EQUIVALENTS.getOrDefault(token, Set.of(token));
    }

    private static Map<String, Set<String>> buildSpellingEquivalents() {
        List<Set<String>> groups = List.of(
            Set.of("aata", "atta", "aattha"),
            Set.of("daal", "dal"),
            Set.of("choti", "chhoti"),
            Set.of("badi", "badee"),
            Set.of("doodh", "dudh"),
            Set.of("udhar", "udhaar"),
            Set.of("biscuit", "biscut", "biskut"),
            Set.of("noodle", "noodles"),
            Set.of("maggi", "maggie", "magi"),
            Set.of("store", "stores"),
            Set.of("sweet", "sweets"),
            Set.of("sharma", "sarma"),
            Set.of("verma", "varma"),
            Set.of("pkt", "packet", "packets"),
            Set.of("cheeni", "chini"),
            Set.of("chai", "chay")
        );
        Map<String, Set<String>> map = new java.util.HashMap<>();
        for (Set<String> group : groups) {
            Set<String> immutable = Set.copyOf(group);
            for (String term : group) {
                map.merge(term, immutable, (a, b) -> {
                    Set<String> merged = new LinkedHashSet<>(a);
                    merged.addAll(b);
                    return Set.copyOf(merged);
                });
            }
        }
        return Map.copyOf(map);
    }

    private record CandidateField(String normalized, String compact, List<String> tokens, int weight) {
    }
}
