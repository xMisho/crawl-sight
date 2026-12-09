package com.crawlsight.model;

import java.net.URI;
import java.util.List;

public record PageInspection(
        int statusCode,
        String title,
        String metaDescription,
        List<Heading> headings,
        String canonicalUrl,
        List<String> internalLinks,
        boolean html,
        List<Hreflang> hreflang,
        List<UrlDeclaration> canonicalDeclarations,
        List<InvalidHreflang> invalidHreflang,
        List<String> metaRobots,
        List<String> xRobotsTags,
        UrlDeclaration redirectLocation
) {
    public PageInspection(int statusCode, String title, String metaDescription, List<Heading> headings,
                          String canonicalUrl, List<String> internalLinks, boolean html, List<Hreflang> hreflang) {
        this(statusCode, title, metaDescription, headings, canonicalUrl, internalLinks, html, hreflang,
                List.of(), List.of(), List.of(), List.of(), null);
    }

    public record UrlDeclaration(String rawValue, URI resolvedUrl) {}

    public record InvalidHreflang(String language, String href, String reason) {}

    public record Hreflang(String language, URI target) {}

    public record Heading(String tag, String text) {}
}
