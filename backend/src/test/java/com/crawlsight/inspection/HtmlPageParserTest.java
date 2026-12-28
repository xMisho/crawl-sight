package com.crawlsight.inspection;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.crawlsight.model.PageInspection;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

class HtmlPageParserTest {
    @Test
    void onlyValidDeclarativeShadowRootsContributeContentButNotDocumentMetadata() throws Exception {
        String html =
                """
                <body><div>
                  <template shadowrootmode=invalid><a href="/invalid">Ignored</a></template>
                  <template shadowrootmode=OPEN>
                    <base href="/unused/"><meta name=robots content=noindex>
                    <h1>Live</h1><a href="one">One</a>
                    <template><a href="/hidden">Unused</a></template>
                    <x-card><template shadowrootmode=closed><a href="two">Two</a></template></x-card>
                  </template>
                  <template shadowrootmode=closed><a href="/duplicate">Unused</a></template>
                </div>
                <button><template shadowrootmode=open><a href="/bad-host">Unused</a></template></button>
                <template><div><template shadowrootmode=open><a href="/nested">Unused</a>
                </template></div></template>
                """;
        var page =
                new HtmlPageParser()
                        .parse(
                                URI.create("https://example.test/"),
                                200,
                                "text/html",
                                html.getBytes(StandardCharsets.UTF_8));
        assertEquals(
                List.of("https://example.test/one", "https://example.test/two"), page.internalLinks());
        assertEquals(1, page.headings().size());
        assertEquals(List.of(), page.metaRobots());
    }

    @Test
    void inertTemplatesLeaveActivePageEvidenceUnchanged() throws Exception {
        var url = URI.create("https://example.test/");
        var parser = new HtmlPageParser();
        String active =
                """
                <html><head><base href="/live/"><link rel="canonical" href="page">
                <meta name="robots" content="index"></head>
                <body><h1>Live</h1><a href="next">Next</a><img src="logo" alt="Logo">
                """;
        String template =
                """
                <template><meta name="robots" content="noindex"><h1>Unused</h1>
                <template><img src="unused"><a href="/unused">Placeholder</a></template>
                </template>
                """;
        var expected = parser.parse(url, 200, "text/html", active.getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of("https://example.test/live/next"), expected.internalLinks());
        String withTemplates =
                active.replace(
                                "<head>",
                                "<head><template><base href=/unused/>"
                                        + "<link rel=canonical href=/unused></template>")
                        + template;
        var withoutBase = withTemplates.replace("<base href=\"/live/\">", "");
        assertEquals(
                List.of("https://example.test/next"),
                parser.parse(url, 200, "text/html", withoutBase.getBytes(StandardCharsets.UTF_8))
                        .internalLinks());
        assertEquals(
                expected,
                parser.parse(url, 200, "text/html", withTemplates.getBytes(StandardCharsets.UTF_8)));
    }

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
