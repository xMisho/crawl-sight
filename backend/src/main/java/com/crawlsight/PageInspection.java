package com.crawlsight;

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
        List<Hreflang> hreflang
) {
    public record Hreflang(String language, URI target) {}

    public record Heading(String tag, String text) {}
}
