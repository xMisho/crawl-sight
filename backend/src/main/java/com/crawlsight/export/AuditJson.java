package com.crawlsight.export;

import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.crawler.CrawlScope;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.model.PageInspection;
import com.crawlsight.model.SeoFinding;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class AuditJson {
    private static final ObjectWriter WRITER = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build().writerWithDefaultPrettyPrinter();
    public static final int SCHEMA_VERSION = 1;

    private AuditJson() {}

    public static void write(Path destination, URI startUrl, CrawlResult crawl, List<SeoFinding> findings,
                             CrawlMetadata metadata)
            throws IOException {
        try (var output = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            write(output, startUrl, crawl, findings, metadata);
        }
    }

    public static void write(OutputStream output, URI startUrl, CrawlResult crawl, List<SeoFinding> findings,
                             CrawlMetadata metadata) throws IOException {
        var coverage = new Coverage(crawl.discoveredUrls(), crawl.discoveryTruncated(),
                crawl.queueTruncated(), crawl.robotsError(), urls(crawl), crawl.filteredUrls(), redirects(crawl, metadata.configuration()));
        var report = new Report(SCHEMA_VERSION, CrawlUrls.normalize(startUrl),
                metadata.startedAt().toString(), metadata.finishedAt().toString(), metadata.configuration(), coverage,
                findings.stream().map(AuditJson::finding).toList(), crawl.sitemap());
        WRITER.writeValue(output, report);
    }

    private static List<UrlCoverage> urls(CrawlResult crawl) {
        List<UrlCoverage> urls = new ArrayList<>();
        for (var entry : crawl.entries()) {
            var page = entry.page();
            if (page == null) {
                urls.add(new UrlCoverage(entry.url(), State.FETCH_ERROR, null, entry.fetchError(), null, null));
            } else {
                var observation = page.html()
                        ? new PageObservation(page.title(), page.internalLinks(), page.hreflang(),
                                page.invalidHreflang(), page.canonicalDestinations(), page.metaDescription(),
                                page.h1Headings(), page.canonicalDeclarations(), page.metaRobots(), page.xRobotsTags())
                        : null;
                urls.add(new UrlCoverage(entry.url(), State.FETCHED, page.statusCode(), null, observation, page.redirectLocation()));
            }
        }
        for (URI url : crawl.robotsSkipped()) {
            urls.add(new UrlCoverage(url, State.SKIPPED_ROBOTS, null, null, null, null));
        }
        for (URI url : crawl.unvisitedUrls()) {
            urls.add(new UrlCoverage(url, State.UNVISITED, null, null, null, null));
        }
        return urls;
    }

    private static List<RedirectChain> redirects(CrawlResult crawl, Configuration configuration) {
        if (configuration.scope() == null || configuration.scope().maxRedirectHops() == 0
                || crawl.entries().isEmpty()) return List.of();
        var observed = new java.util.LinkedHashMap<URI, RedirectHop>();
        var rules = configuration.scope().rules(crawl.entries().getFirst().url());
        for (var entry : crawl.entries()) {
            var page = entry.page();
            if (page == null || !CrawlUrls.isRedirect(page.statusCode()) || page.redirectLocation() == null) continue;
            var target = page.redirectLocation().resolvedUrl();
            if (target != null && CrawlUrls.isHttpUrlWithoutCredentials(target)) {
                observed.put(entry.url(), new RedirectHop(entry.url(), page.statusCode(), rules.normalize(target)));
            }
        }
        var chains = new ArrayList<RedirectChain>();
        for (var source : observed.keySet()) {
            var steps = new ArrayList<RedirectHop>();
            var visited = new java.util.HashSet<URI>();
            URI url = source;
            while (steps.size() < configuration.scope().maxRedirectHops() && observed.containsKey(url) && visited.add(url)) {
                var hop = observed.get(url);
                steps.add(hop);
                url = hop.target();
            }
            chains.add(new RedirectChain(source, List.copyOf(steps), visited.contains(url)));
        }
        return chains;
    }

    private record RedirectHop(URI url, int status, URI target) {}
    private record RedirectChain(URI source, List<RedirectHop> hops, boolean loop) {}

    private static Finding finding(SeoFinding finding) {
        var classification = finding.classification();
        return new Finding(finding.key(), finding.message(), classification.severity(),
                classification.category(), finding.evidence());
    }

    public record CrawlMetadata(Instant startedAt, Instant finishedAt, Configuration configuration) {}

    public record Configuration(int maxPages, int maxDiscoveredUrls, int maxPendingUrls, long delayMillis, CrawlScope scope) {
        public Configuration(int maxPages, int maxDiscoveredUrls, int maxPendingUrls, long delayMillis) {
            this(maxPages, maxDiscoveredUrls, maxPendingUrls, delayMillis, null);
        }
    }

    private record Report(int schemaVersion, URI startUrl, String startedAt, String finishedAt,
                          Configuration configuration, Coverage coverage, List<Finding> findings,
                          @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                          com.crawlsight.crawler.SitemapCoverage sitemap) {}

    private record Coverage(int discoveredUrls, boolean discoveryTruncated, boolean queueTruncated,
                            String robotsError, List<UrlCoverage> urls,
                            List<com.crawlsight.crawler.SiteCrawler.FilteredUrl> filteredUrls,
                            List<RedirectChain> redirectChains) {}

    private record UrlCoverage(URI url, State state, Integer statusCode, String fetchError, PageObservation html,
                               PageInspection.UrlDeclaration redirectLocation) {}

    private record PageObservation(String title, List<String> internalLinks, List<PageInspection.Hreflang> hreflang,
                                   List<PageInspection.InvalidHreflang> invalidHreflang,
                                   List<String> canonicalDestinations, String metaDescription, List<String> h1Headings,
                                   List<PageInspection.UrlDeclaration> canonicalDeclarations,
                                   List<String> metaRobots, List<String> xRobotsTags) {}

    private record Finding(SeoFinding.Key key, String message, SeoFinding.Severity severity,
                           SeoFinding.Category category, Map<String, ?> evidence) {}

    private enum State { FETCHED, FETCH_ERROR, SKIPPED_ROBOTS, UNVISITED }
}
