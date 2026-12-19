package com.crawlsight.model;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.CrawlUrls;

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
        UrlDeclaration redirectLocation,
        ContentMetrics contentMetrics
) {
    public PageInspection(int statusCode, String title, String metaDescription, List<Heading> headings,
                          String canonicalUrl, List<String> internalLinks, boolean html, List<Hreflang> hreflang,
                          List<UrlDeclaration> canonicalDeclarations, List<InvalidHreflang> invalidHreflang,
                          List<String> metaRobots, List<String> xRobotsTags, UrlDeclaration redirectLocation) {
        this(statusCode, title, metaDescription, headings, canonicalUrl, internalLinks, html, hreflang,
                canonicalDeclarations, invalidHreflang, metaRobots, xRobotsTags, redirectLocation, null);
    }

    public PageInspection(int statusCode, String title, String metaDescription, List<Heading> headings,
                          String canonicalUrl, List<String> internalLinks, boolean html, List<Hreflang> hreflang) {
        this(statusCode, title, metaDescription, headings, canonicalUrl, internalLinks, html, hreflang,
                List.of(), List.of(), List.of(), List.of(), null);
    }

    public List<String> h1Headings() {
        return headings.stream().peek(heading -> Cancellation.check()).filter(heading -> heading.tag().equals("h1")).map(Heading::text).toList();
    }

    public List<String> canonicalDestinations() {
        return canonicalDeclarations.stream()
                .peek(declaration -> Cancellation.check())
                .map(UrlDeclaration::resolvedUrl)
                .filter(url -> url != null && CrawlUrls.isHttpUrlWithoutCredentials(url))
                .map(CrawlUrls::normalize)
                .distinct()
                .map(URI::toASCIIString)
                .sorted((left, right) -> {
                    Cancellation.check();
                    return left.compareTo(right);
                })
                .toList();
    }

    public record UrlDeclaration(String rawValue, URI resolvedUrl) {}

    public record InvalidHreflang(String language, String href, String reason) {}

    public record Hreflang(String language, URI target) {}

    public record Heading(String tag, String text) {}
}
