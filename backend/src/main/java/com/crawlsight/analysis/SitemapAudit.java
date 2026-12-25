package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.model.SeoFinding;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

final class SitemapAudit {
    private SitemapAudit() {}

    static List<Finding> evaluate(CrawlResult crawl) {
        if (crawl.sitemap() == null) return List.of();
        var findings = new ArrayList<Finding>();
        var declarations = new HashMap<URI, com.crawlsight.crawler.SitemapDiscovery.Entry>();
        var duplicates = new HashSet<URI>();
        var pages = new HashMap<URI, com.crawlsight.model.PageInspection>();
        for (var entry : crawl.entries()) {
            if (entry.page() != null) pages.put(CrawlUrls.normalize(entry.url()), entry.page());
        }
        for (var evidence : crawl.sitemap().urls()) {
            Cancellation.check();
            var declaration = evidence.declaration();
            URI url = declaration.url();
            var location = new java.util.LinkedHashMap<String, Object>();
            location.put("sitemap", declaration.sitemap().toString());
            location.put(
                    "originalUrl",
                    declaration.originalUrl() == null ? "" : declaration.originalUrl());
            if (url == null || "ORIGIN".equals(declaration.exclusion())) {
                findings.add(
                        new Finding(
                                Rule.SITEMAP_INVALID_URL,
                                declaration.sitemap(),
                                declaration.originalUrl() == null ? "" : declaration.originalUrl(),
                                Map.copyOf(location)));
                continue;
            }
            var first = declarations.putIfAbsent(url, declaration);
            if (first != null) {
                if (duplicates.add(url)) {
                    location.put("firstSitemap", first.sitemap().toString());
                    location.put("firstOriginalUrl", first.originalUrl());
                    findings.add(
                            new Finding(Rule.SITEMAP_DUPLICATE_URL, url, "", Map.copyOf(location)));
                }
                continue;
            }
            var page = pages.get(url);
            if (page == null || !"FETCHED".equals(evidence.outcome())) continue;
            int status = page.statusCode();
            location.put("statusCode", status);
            if (status >= 400 && status < 600) {
                findings.add(
                        new Finding(
                                status < 500 ? Rule.SITEMAP_URL_4XX : Rule.SITEMAP_URL_5XX,
                                url,
                                "",
                                Map.copyOf(location)));
            } else if (CrawlUrls.isRedirect(status)) {
                if (page.redirectLocation() != null)
                    location.put("redirectLocation", page.redirectLocation());
                findings.add(new Finding(Rule.SITEMAP_URL_REDIRECT, url, "", Map.copyOf(location)));
            } else if (status >= 200 && status < 300) {
                if (Indexability.directives(page.metaRobots(), page.xRobotsTags()).noindex()) {
                    var directives = new java.util.LinkedHashMap<>(location);
                    directives.put("metaRobots", page.metaRobots());
                    directives.put("xRobotsTags", page.xRobotsTags());
                    findings.add(
                            new Finding(Rule.SITEMAP_URL_NOINDEX, url, "", Map.copyOf(directives)));
                }
                var canonicals =
                        page.canonicalDestinations().stream()
                                .filter(
                                        target ->
                                                !URI.create(target)
                                                        .equals(CrawlUrls.canonicalIdentity(url)))
                                .toList();
                if (!canonicals.isEmpty()) {
                    location.put("canonicalDestinations", canonicals);
                    findings.add(
                            new Finding(
                                    Rule.SITEMAP_URL_CANONICAL_ELSEWHERE,
                                    url,
                                    "",
                                    Map.copyOf(location)));
                }
            }
        }
        return findings.stream().distinct().toList();
    }

    enum Rule {
        SITEMAP_URL_4XX(
                SeoFinding.Severity.HIGH,
                "Remove this URL from the sitemap or restore a successful response."),
        SITEMAP_URL_5XX(
                SeoFinding.Severity.HIGH,
                "Fix the server error or remove the URL from the sitemap."),
        SITEMAP_URL_REDIRECT(
                SeoFinding.Severity.MEDIUM,
                "Replace this sitemap URL with its eligible final destination."),
        SITEMAP_URL_NOINDEX(
                SeoFinding.Severity.HIGH,
                "Remove this URL from the sitemap or remove the noindex directive."),
        SITEMAP_URL_CANONICAL_ELSEWHERE(
                SeoFinding.Severity.MEDIUM, "List the canonical URL in the sitemap."),
        SITEMAP_DUPLICATE_URL(SeoFinding.Severity.LOW, "Keep a single declaration for this URL."),
        SITEMAP_INVALID_URL(
                SeoFinding.Severity.MEDIUM,
                "Use an absolute URL within the sitemap's approved origin.");

        final SeoFinding.Severity severity;
        final String message;

        Rule(SeoFinding.Severity severity, String message) {
            this.severity = severity;
            this.message = message;
        }

        SeoRule.Descriptor descriptor() {
            return new SeoRule.Descriptor(name(), SeoFinding.Category.ON_PAGE);
        }
    }

    record Finding(Rule rule, URI source, String qualifier, Map<String, Object> evidence)
            implements SeoFinding {
        @Override
        public Key key() {
            return new Key(rule.name(), source, "", qualifier);
        }

        @Override
        public String message() {
            return rule.message;
        }

        @Override
        public Classification classification() {
            return new Classification(rule.severity, Category.ON_PAGE);
        }
    }
}
