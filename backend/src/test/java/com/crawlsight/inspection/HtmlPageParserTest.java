package com.crawlsight.inspection;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.crawlsight.model.PageInspection;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

class HtmlPageParserTest {
    @Test
    void retainsCanonicalAndRobotsEvidenceAndSeparatesMalformedHreflang() throws Exception {
        String html =
                """
                <html><head>
                  <meta name="ROBOTS" content="noindex, follow">
                  <meta name="robots" content="nofollow">
                  <link rel="canonical" href="/en">
                  <link rel="alternate canonical" href="https://example.test/other">
                  <link rel="canonical">
                  <link rel="alternate" hreflang="tr" href="/tr">
                  <link rel="alternate" hreflang="x-default" href="/en">
                  <link rel="alternate" hreflang="en_US" href="/en-us">
                  <link rel="alternate" hreflang="de" href="http://[invalid">
                  <link rel="alternate" hreflang="it">
                </head></html>
                """;
        URI origin = URI.create("https://example.test/");
        var page =
                new HtmlPageParser()
                        .parse(
                                origin.resolve("en"),
                                200,
                                "text/html",
                                html.getBytes(StandardCharsets.UTF_8));

        assertEquals(List.of("noindex, follow", "nofollow"), page.metaRobots());
        assertEquals(origin.resolve("en").toString(), page.canonicalUrl());
        assertEquals(
                List.of(
                        new PageInspection.UrlDeclaration("/en", origin.resolve("en")),
                        new PageInspection.UrlDeclaration(
                                "https://example.test/other", origin.resolve("other")),
                        new PageInspection.UrlDeclaration("", null)),
                page.canonicalDeclarations());
        assertEquals(
                List.of(
                        new PageInspection.Hreflang("tr", origin.resolve("tr")),
                        new PageInspection.Hreflang("x-default", origin.resolve("en"))),
                page.hreflang());
        assertEquals(
                List.of(
                        new PageInspection.InvalidHreflang(
                                "en_US",
                                "/en-us",
                                "Expected language, optional script, and optional region in that"
                                        + " order"),
                        new PageInspection.InvalidHreflang(
                                "de", "http://[invalid", "Missing or invalid HTTP(S) target"),
                        new PageInspection.InvalidHreflang(
                                "it", "", "Missing or invalid HTTP(S) target")),
                page.invalidHreflang());
    }
}
