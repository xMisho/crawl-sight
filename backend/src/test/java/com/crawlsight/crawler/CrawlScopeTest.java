package com.crawlsight.crawler;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

class CrawlScopeTest {
    private static final URI SEED = URI.create("https://example.test/docs/");

    @Test
    void unicodeScopeAcceptsEncodedSpellingButNotEscapedSeparators() {
        var rules =
                new CrawlScope("/café", null, null, null, null, null, null, null, false, null, null)
                        .rules(SEED);
        assertNull(rules.rejection(rules.normalize(SEED.resolve("/café/item")), 1));
        assertEquals(
                "SUBDIRECTORY",
                rules.rejection(rules.normalize(SEED.resolve("/caf%C3%A9%2Fitem")), 1));
    }

    @Test
    void preservesMeaningfulQueriesAndEnforcesScopeBeforeFetching() {
        var scope =
                new CrawlScope(
                        "/docs",
                        1,
                        List.of(),
                        List.of("/docs"),
                        List.of("/docs/private"),
                        List.of(),
                        List.of("preview=true"),
                        List.of("session"),
                        true,
                        2,
                        4);
        var rules = scope.rules(SEED);
        var item =
                rules.normalize(
                        SEED.resolve("item?sku=a%2Bb&sku=c&utm_source=sample&session=1#top"));
        assertEquals(SEED.resolve("item?sku=a%2Bb&sku=c"), item);
        assertNull(rules.rejection(item, 1));
        assertEquals("DEPTH", rules.rejection(item, 2));
        assertEquals("EXCLUDE", rules.rejection(SEED.resolve("private/item"), 1));
        assertEquals("EXCLUDE", rules.rejection(SEED.resolve("item?preview=true"), 1));
        assertEquals("SUBDIRECTORY", rules.rejection(SEED.resolve("/docs-old/item"), 1));
        assertEquals("SUBDIRECTORY", rules.rejection(SEED.resolve("%2e%2e/outside"), 1));
        assertEquals("ORIGIN", rules.rejection(URI.create("https://other.test/docs/"), 1));
        assertEquals(
                SEED.resolve("item?utm_source=sample"),
                CrawlScope.DEFAULT.rules(SEED).normalize(SEED.resolve("item?utm_source=sample")));
    }

    @Test
    void rejectsUnsupportedRegexAndOffOriginSeeds() {
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new CrawlScope(
                                null,
                                null,
                                null,
                                null,
                                null,
                                List.of("(a)\\1"),
                                null,
                                null,
                                false,
                                0,
                                null));
        var scope =
                new CrawlScope(
                        null,
                        null,
                        List.of("https://other.test/"),
                        null,
                        null,
                        null,
                        null,
                        null,
                        false,
                        0,
                        null);
        assertThrows(IllegalArgumentException.class, () -> scope.rules(SEED).seeds(SEED));
    }
}
