package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.model.PageInspection;
import com.crawlsight.model.SeoFinding;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public final class DestinationHealth implements SeoRule {
    public static final String CANONICAL_ERROR = "CANONICAL_TARGET_ERROR";
    public static final String CANONICAL_REDIRECT = "CANONICAL_TARGET_REDIRECT";
    public static final String HREFLANG_ERROR = "HREFLANG_TARGET_ERROR";
    public static final String LINK_REDIRECT = "INTERNAL_LINK_REDIRECT";

    @Override
    public List<Descriptor> descriptors() {
        return List.of(
                new Descriptor(CANONICAL_ERROR, SeoFinding.Category.ON_PAGE),
                new Descriptor(CANONICAL_REDIRECT, SeoFinding.Category.ON_PAGE),
                new Descriptor(HREFLANG_ERROR, SeoFinding.Category.INTERNATIONAL_SEO),
                new Descriptor(LINK_REDIRECT, SeoFinding.Category.INTERNAL_LINKS));
    }

    @Override
    public List<Finding> evaluate(List<AuditPage> pages) {
        Map<URI, PageInspection> responses = new HashMap<>();
        for (var page : pages) {
            Cancellation.check();
            responses.put(CrawlUrls.normalize(page.url()), page.inspection());
        }

        Map<SeoFinding.Key, Finding> findings = new LinkedHashMap<>();
        for (var page : pages) {
            Cancellation.check();
            if (!page.successfulHtml()) continue;
            URI source = CrawlUrls.normalize(page.url());
            for (String value : page.inspection().canonicalDestinations()) {
                Cancellation.check();
                URI target = URI.create(value);
                var response = responses.get(target);
                if (response == null) continue;
                if (isError(response.statusCode())) {
                    add(findings, CANONICAL_ERROR, source, target, "", response);
                } else if (CrawlUrls.isRedirect(response.statusCode())) {
                    add(findings, CANONICAL_REDIRECT, source, target, "", response);
                }
            }
            for (var alternate : page.inspection().hreflang()) {
                Cancellation.check();
                URI target = CrawlUrls.normalize(alternate.target());
                var response = responses.get(target);
                if (response != null && isError(response.statusCode())) {
                    add(
                            findings,
                            HREFLANG_ERROR,
                            source,
                            target,
                            alternate.language().toLowerCase(Locale.ROOT),
                            response);
                }
            }
            for (String value : page.inspection().internalLinks()) {
                Cancellation.check();
                URI target = CrawlUrls.normalize(URI.create(value));
                var response = responses.get(target);
                if (response != null && CrawlUrls.isRedirect(response.statusCode())) {
                    add(findings, LINK_REDIRECT, source, target, "", response);
                }
            }
        }
        return new ArrayList<>(findings.values());
    }

    private static void add(
            Map<SeoFinding.Key, Finding> findings,
            String rule,
            URI source,
            URI target,
            String language,
            PageInspection response) {
        var finding =
                new Finding(
                        rule,
                        source,
                        target,
                        language,
                        response.statusCode(),
                        response.redirectLocation());
        findings.putIfAbsent(finding.key(), finding);
    }

    private static boolean isError(int status) {
        return status >= 400 && status < 600;
    }

    public record Finding(
            String rule,
            URI source,
            URI target,
            String language,
            int statusCode,
            PageInspection.UrlDeclaration redirectLocation)
            implements SeoFinding {
        @Override
        public Key key() {
            return new Key(rule, source, target.toASCIIString(), language);
        }

        @Override
        public Classification classification() {
            return switch (rule) {
                case HREFLANG_ERROR ->
                        new Classification(Severity.MEDIUM, Category.INTERNATIONAL_SEO);
                case LINK_REDIRECT -> new Classification(Severity.LOW, Category.INTERNAL_LINKS);
                default -> new Classification(Severity.MEDIUM, Category.ON_PAGE);
            };
        }

        @Override
        public String message() {
            return switch (rule) {
                case CANONICAL_ERROR -> "Canonical target returns an HTTP error";
                case CANONICAL_REDIRECT -> "Canonical target redirects";
                case HREFLANG_ERROR -> "Hreflang target returns an HTTP error";
                case LINK_REDIRECT -> "Internal link points to a redirect";
                default -> throw new IllegalStateException("Unknown destination rule: " + rule);
            };
        }

        @Override
        public Map<String, ?> evidence() {
            return redirectLocation == null
                    ? Map.of("statusCode", statusCode)
                    : Map.of("statusCode", statusCode, "redirectLocation", redirectLocation);
        }
    }
}
