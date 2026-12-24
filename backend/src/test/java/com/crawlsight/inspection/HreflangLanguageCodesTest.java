package com.crawlsight.inspection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.util.Map;

class HreflangLanguageCodesTest {
    @Test
    void acceptsAssignedLanguageScriptAndRegionCodesAndFallback() {
        for (String code :
                new String[] {
                    "en",
                    "TR",
                    "en-GB",
                    "de-BE",
                    "zh-Hans",
                    "zh-Hant-TW",
                    "sr-Latn-RS",
                    "es-AR",
                    "he",
                    "X-DEFAULT"
                }) {
            assertNull(HreflangLanguageCodes.problem(code), code);
        }
    }

    @Test
    void distinguishesUnsupportedCodesFromMalformedTags() {
        var cases =
                Map.ofEntries(
                        Map.entry("", "Missing language tag"),
                        Map.entry(
                                "en_US",
                                "Expected language, optional script, and optional region in that"
                                        + " order"),
                        Map.entry(
                                "es-419",
                                "Expected language, optional script, and optional region in that"
                                        + " order"),
                        Map.entry(
                                "x-default-US",
                                "Expected language, optional script, and optional region in that"
                                        + " order"),
                        Map.entry(
                                "fil",
                                "Expected language, optional script, and optional region in that"
                                        + " order"),
                        Map.entry("xx-US", "Unknown ISO 639-1 language code"),
                        Map.entry("mo", "Unknown ISO 639-1 language code"),
                        Map.entry("iw", "Unknown ISO 639-1 language code"),
                        Map.entry("zh-Fake", "Unknown ISO 15924 script code"),
                        Map.entry("en-UK", "Unknown or reserved ISO 3166-1 alpha-2 region code"),
                        Map.entry("en-EU", "Unknown or reserved ISO 3166-1 alpha-2 region code"));
        cases.forEach(
                (code, reason) -> assertEquals(reason, HreflangLanguageCodes.problem(code), code));
    }
}
