package com.crawlsight.inspection;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class HreflangLanguageCodes {
    private static final Pattern TAG =
            Pattern.compile("([a-z]{2})(?:-([a-z]{4}))?(?:-([a-z]{2}))?");
    private static final Set<String> LANGUAGES = loadCodes("iso639-1.txt");
    private static final Set<String> REGIONS =
            Locale.getISOCountries(Locale.IsoCountryCode.PART1_ALPHA2);
    private static final Set<String> SCRIPTS = loadCodes("iso15924.txt");

    private HreflangLanguageCodes() {}

    static String problem(String language) {
        if (language.isEmpty()) {
            return "Missing language tag";
        }
        String normalized = language.toLowerCase(Locale.ROOT);
        if (normalized.equals("x-default")) {
            return null;
        }

        var parts = TAG.matcher(normalized);
        if (!parts.matches()) {
            return "Expected language, optional script, and optional region in that order";
        }
        if (!LANGUAGES.contains(parts.group(1))) {
            return "Unknown ISO 639-1 language code";
        }
        if (parts.group(2) != null && !SCRIPTS.contains(parts.group(2))) {
            return "Unknown ISO 15924 script code";
        }
        if (parts.group(3) != null && !REGIONS.contains(parts.group(3).toUpperCase(Locale.ROOT))) {
            return "Unknown or reserved ISO 3166-1 alpha-2 region code";
        }
        return null;
    }

    private static Set<String> loadCodes(String resource) {
        var input = HreflangLanguageCodes.class.getResourceAsStream(resource);
        if (input == null) {
            throw new IllegalStateException("Missing language-code resource: " + resource);
        }
        try (var reader =
                new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            return reader.lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException exception) {
            throw new UncheckedIOException(
                    "Could not load language-code resource: " + resource, exception);
        }
    }
}
