package com.crawlsight.crawler;

import com.crawlsight.api.jobs.DestinationPolicy.ApprovedDestination;
import com.crawlsight.http.HttpFetcher;
import com.crawlsight.inspection.PageInspector;
import com.crawlsight.model.PageInspection;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.function.Consumer;

@Component
public class SiteCrawler {
    public static final int DEFAULT_DISCOVERY_LIMIT = 10_000;
    public static final int DEFAULT_QUEUE_LIMIT = 2_000;
    public static final Duration DEFAULT_DELAY = HttpFetcher.DEFAULT_DELAY;

    private final PageInspector inspector;

    private final HttpFetcher fetcher;

    public SiteCrawler(PageInspector inspector, HttpFetcher fetcher) {
        this.inspector = inspector;
        this.fetcher = fetcher;
    }

    public CrawlResult crawl(URI startUrl, int maxPages) throws InterruptedException {
        return crawl(startUrl, maxPages, DEFAULT_DELAY);
    }

    public CrawlResult crawl(URI startUrl, int maxPages, Duration delay)
            throws InterruptedException {
        return crawl(startUrl, maxPages, delay, DEFAULT_DISCOVERY_LIMIT, DEFAULT_QUEUE_LIMIT);
    }

    public CrawlResult crawl(
            URI startUrl, int maxPages, Duration delay, int maxDiscovered, int maxPending)
            throws InterruptedException {
        validateLimits(maxPages, delay, maxDiscovered, maxPending);
        if (!CrawlUrls.isHttpUrlWithoutCredentials(startUrl)) {
            throw new IllegalArgumentException(
                    "Enter an absolute HTTP or HTTPS URL without credentials.");
        }

        URI seed = CrawlUrls.normalize(startUrl);
        try (var requests = fetcher.openSession(seed, delay)) {
            return crawl(
                    seed,
                    maxPages,
                    maxDiscovered,
                    maxPending,
                    requests,
                    ignored -> {},
                    CrawlScope.DEFAULT);
        }
    }

    public CrawlResult crawlApproved(
            ApprovedDestination destination,
            int maxPages,
            Duration delay,
            int maxDiscovered,
            int maxPending)
            throws IOException, InterruptedException {
        return crawlApproved(
                destination, maxPages, delay, maxDiscovered, maxPending, ignored -> {});
    }

    public CrawlResult crawlApproved(
            ApprovedDestination destination,
            int maxPages,
            Duration delay,
            int maxDiscovered,
            int maxPending,
            Consumer<Progress> progress)
            throws IOException, InterruptedException {
        return crawlApproved(
                destination,
                maxPages,
                delay,
                maxDiscovered,
                maxPending,
                progress,
                CrawlScope.DEFAULT);
    }

    public CrawlResult crawlApproved(
            ApprovedDestination destination,
            int maxPages,
            Duration delay,
            int maxDiscovered,
            int maxPending,
            Consumer<Progress> progress,
            CrawlScope scope)
            throws IOException, InterruptedException {
        validateLimits(maxPages, delay, maxDiscovered, maxPending);
        checkCancelled();
        try (var requests = fetcher.openApprovedSession(destination, delay)) {
            return crawl(
                    destination.url(),
                    maxPages,
                    maxDiscovered,
                    maxPending,
                    requests,
                    progress,
                    scope);
        }
    }

    private static void validateLimits(
            int maxPages, Duration delay, int maxDiscovered, int maxPending) {
        if (maxDiscovered < 1) {
            throw new IllegalArgumentException("The discovery limit must be a positive integer.");
        }
        if (maxPending < 1) {
            throw new IllegalArgumentException(
                    "The pending queue limit must be a positive integer.");
        }
        if (delay.isZero() || delay.isNegative()) {
            throw new IllegalArgumentException("The request delay must be positive.");
        }
        if (maxPages < 1) {
            throw new IllegalArgumentException("The page limit must be a positive integer.");
        }
    }

    private CrawlResult crawl(
            URI seed,
            int maxPages,
            int maxDiscovered,
            int maxPending,
            HttpFetcher.RequestSession requests,
            Consumer<Progress> progress,
            CrawlScope scope)
            throws InterruptedException {
        checkCancelled();
        var rules = scope.rules(seed);
        var seeds = rules.seeds(seed);
        if (seeds.size() > Math.min(maxPending, maxDiscovered)) {
            throw new IllegalArgumentException("Seeds exceed the frontier budget.");
        }
        progress.accept(new Progress(0, seeds.size(), seeds.size(), 0));
        RobotsPolicy robots = RobotsPolicy.load(seed, requests);
        var sitemap =
                scope.sitemaps().enabled()
                        ? SitemapDiscovery.discover(seed, rules, scope.sitemaps(), robots, requests)
                        : null;
        var sitemapEntries =
                sitemap == null
                        ? List.<SitemapDiscovery.Entry>of().iterator()
                        : sitemap.entries().iterator();
        Set<URI> sitemapAdmitted = new java.util.LinkedHashSet<>();
        var sitemapFrontierExclusions = new java.util.LinkedHashMap<URI, String>();
        Queue<Visit> pending = new ArrayDeque<>();
        var filtered = new java.util.LinkedHashMap<URI, String>();
        var queryVariants = new java.util.HashMap<String, Integer>();
        Set<URI> discovered = new HashSet<>();
        List<CrawlEntry> entries = new ArrayList<>();
        List<URI> robotsSkipped = new ArrayList<>();
        boolean discoveryTruncated = false;
        boolean queueTruncated = false;
        for (URI start : seeds) {
            pending.add(new Visit(start, 0, 0));
            discovered.add(start);
            if (scope.maxQueryVariantsPerPath() != null && start.getRawQuery() != null) {
                queryVariants.merge(start.getRawPath(), 1, Integer::sum);
            }
        }

        int remainingLinkObservations = LinkArchitecture.MAX_EDGES;
        while (entries.size() < maxPages && (!pending.isEmpty() || sitemapEntries.hasNext())) {
            while (pending.isEmpty() && sitemapEntries.hasNext()) {
                checkCancelled();
                var entry = sitemapEntries.next();
                URI target = entry.url();
                if (entry.exclusion() != null || discovered.contains(target)) continue;
                if (discovered.size() == maxDiscovered) {
                    discoveryTruncated = true;
                    sitemapFrontierExclusions.putIfAbsent(target, "DISCOVERY_LIMIT");
                    continue;
                }
                boolean trackQuery =
                        scope.maxQueryVariantsPerPath() != null && target.getRawQuery() != null;
                if (trackQuery
                        && queryVariants.getOrDefault(target.getRawPath(), 0)
                                >= scope.maxQueryVariantsPerPath()) {
                    sitemapFrontierExclusions.putIfAbsent(target, "QUERY_VARIANTS");
                    continue;
                }
                discovered.add(target);
                sitemapAdmitted.add(target);
                pending.add(new Visit(target, -1, 0));
                if (trackQuery) queryVariants.merge(target.getRawPath(), 1, Integer::sum);
            }
            if (pending.isEmpty()) break;
            checkCancelled();
            Visit visit = pending.remove();
            URI url = visit.url();
            if (!robots.allows(url)) {
                robotsSkipped.add(url);
                progress.accept(
                        new Progress(
                                entries.size(),
                                discovered.size(),
                                pending.size(),
                                robotsSkipped.size()));
                continue;
            }
            try {
                PageInspection page = inspector.inspect(url, requests);
                checkCancelled();
                if (scope.removeTrackingParameters() || !scope.excludeParameters().isEmpty()) {
                    page = normalizeObservation(page, rules);
                }
                page = page.limitLinkObservations(remainingLinkObservations);
                if (page.linkObservations() != null)
                    remainingLinkObservations -= page.linkObservations().links().size();
                entries.add(new CrawlEntry(url, page, null));
                boolean followRedirect =
                        scope.maxRedirectHops() > visit.redirectHops()
                                && CrawlUrls.isRedirect(page.statusCode())
                                && page.redirectLocation() != null
                                && page.redirectLocation().resolvedUrl() != null;
                List<String> links =
                        followRedirect
                                ? List.of(page.redirectLocation().resolvedUrl().toString())
                                : page.statusCode() >= 200 && page.statusCode() < 300
                                        ? page.internalLinks()
                                        : List.of();
                if (visit.depth() < 0 && scope.maxDepth() != null) links = List.of();
                for (String link : links) {
                    checkCancelled();
                    URI raw = URI.create(link);
                    if (!CrawlUrls.isHttpUrlWithoutCredentials(raw)) continue;
                    URI target = rules.normalize(raw);
                    int depth = visit.depth() < 0 ? -1 : visit.depth() + 1;
                    String rejection = rules.rejection(target, depth);
                    if (rejection != null) {
                        if (!discovered.contains(target) && filtered.size() < maxDiscovered)
                            filtered.putIfAbsent(target, rejection);
                        continue;
                    }
                    boolean trackQuery =
                            scope.maxQueryVariantsPerPath() != null && target.getRawQuery() != null;
                    if (trackQuery
                            && queryVariants.getOrDefault(target.getRawPath(), 0)
                                    >= scope.maxQueryVariantsPerPath()) {
                        if (!discovered.contains(target) && filtered.size() < maxDiscovered) {
                            filtered.putIfAbsent(target, "QUERY_VARIANTS");
                        }
                        continue;
                    }
                    boolean discoveryFull = discovered.size() == maxDiscovered;
                    boolean queueFull = pending.size() == maxPending;
                    if (discoveryFull || queueFull) {
                        if (discovered.contains(target)) continue;
                        discoveryTruncated |= discoveryFull;
                        queueTruncated |= !discoveryFull;
                        break;
                    }
                    if (discovered.add(target)) {
                        pending.add(
                                new Visit(
                                        target,
                                        depth,
                                        followRedirect ? visit.redirectHops() + 1 : 0));
                        if (trackQuery) queryVariants.merge(target.getRawPath(), 1, Integer::sum);
                    }
                }
            } catch (IOException exception) {
                String message = exception.getMessage();
                entries.add(
                        new CrawlEntry(
                                url,
                                null,
                                message == null ? exception.getClass().getSimpleName() : message));
            }
            checkCancelled();
            progress.accept(
                    new Progress(
                            entries.size(),
                            discovered.size(),
                            pending.size(),
                            robotsSkipped.size()));
        }

        checkCancelled();
        var filteredUrls =
                filtered.entrySet().stream()
                        .map(e -> new FilteredUrl(e.getKey(), e.getValue()))
                        .toList();
        var sitemapCoverage =
                sitemap == null
                        ? null
                        : SitemapCoverage.summarize(
                                sitemap,
                                entries,
                                seeds,
                                sitemapAdmitted,
                                sitemapFrontierExclusions,
                                robotsSkipped,
                                rules,
                                maxDiscovered,
                                discoveryTruncated
                                        || queueTruncated
                                        || !pending.isEmpty()
                                        || sitemapEntries.hasNext()
                                        || !robotsSkipped.isEmpty());
        boolean incomplete =
                discoveryTruncated
                        || queueTruncated
                        || !pending.isEmpty()
                        || !filteredUrls.isEmpty()
                        || !robotsSkipped.isEmpty()
                        || robots.error() != null
                        || sitemapEntries.hasNext();
        var architecture =
                LinkArchitecture.build(
                        entries,
                        seeds,
                        rules,
                        sitemapCoverage,
                        incomplete,
                        scope.effectiveArchitectureDepth());
        return new CrawlResult(
                List.copyOf(entries),
                pending.size(),
                List.copyOf(robotsSkipped),
                robots.error(),
                discovered.size(),
                discoveryTruncated,
                queueTruncated,
                pending.stream().map(Visit::url).toList(),
                filteredUrls,
                sitemapCoverage,
                architecture);
    }

    private static PageInspection normalizeObservation(
            PageInspection page, CrawlScope.Rules rules) {
        return new PageInspection(
                page.statusCode(),
                page.title(),
                page.metaDescription(),
                page.headings(),
                page.canonicalUrl(),
                page.internalLinks().stream()
                        .map(link -> rules.observedTarget(URI.create(link)).toString())
                        .distinct()
                        .toList(),
                page.html(),
                page.hreflang().stream()
                        .map(
                                link ->
                                        new PageInspection.Hreflang(
                                                link.language(),
                                                rules.observedTarget(link.target())))
                        .distinct()
                        .toList(),
                page.canonicalDeclarations().stream()
                        .map(
                                link ->
                                        link.resolvedUrl() == null
                                                ? link
                                                : new PageInspection.UrlDeclaration(
                                                        link.rawValue(),
                                                        rules.observedTarget(link.resolvedUrl())))
                        .toList(),
                page.invalidHreflang(),
                page.metaRobots(),
                page.xRobotsTags(),
                page.redirectLocation(),
                page.contentMetrics(),
                page.linkObservations());
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
    }

    private record Visit(URI url, int depth, int redirectHops) {}

    public record FilteredUrl(URI url, String reason) {}

    public record Progress(
            int attemptedPages, int discoveredUrls, int pendingUrls, int robotsSkipped) {}

    public record CrawlResult(
            List<CrawlEntry> entries,
            int remainingUrls,
            List<URI> robotsSkipped,
            String robotsError,
            int discoveredUrls,
            boolean discoveryTruncated,
            boolean queueTruncated,
            List<URI> unvisitedUrls,
            List<FilteredUrl> filteredUrls,
            SitemapCoverage sitemap,
            LinkArchitecture architecture) {
        public CrawlResult(
                List<CrawlEntry> entries,
                int remainingUrls,
                List<URI> robotsSkipped,
                String robotsError,
                int discoveredUrls,
                boolean discoveryTruncated,
                boolean queueTruncated,
                List<URI> unvisitedUrls,
                List<FilteredUrl> filteredUrls,
                SitemapCoverage sitemap) {
            this(
                    entries,
                    remainingUrls,
                    robotsSkipped,
                    robotsError,
                    discoveredUrls,
                    discoveryTruncated,
                    queueTruncated,
                    unvisitedUrls,
                    filteredUrls,
                    sitemap,
                    null);
        }

        public CrawlResult(
                List<CrawlEntry> entries,
                int remainingUrls,
                List<URI> robotsSkipped,
                String robotsError,
                int discoveredUrls,
                boolean discoveryTruncated,
                boolean queueTruncated,
                List<URI> unvisitedUrls,
                List<FilteredUrl> filteredUrls) {
            this(
                    entries,
                    remainingUrls,
                    robotsSkipped,
                    robotsError,
                    discoveredUrls,
                    discoveryTruncated,
                    queueTruncated,
                    unvisitedUrls,
                    filteredUrls,
                    null);
        }

        public CrawlResult(
                List<CrawlEntry> entries,
                int remainingUrls,
                List<URI> robotsSkipped,
                String robotsError,
                int discoveredUrls,
                boolean discoveryTruncated,
                boolean queueTruncated,
                List<URI> unvisitedUrls) {
            this(
                    entries,
                    remainingUrls,
                    robotsSkipped,
                    robotsError,
                    discoveredUrls,
                    discoveryTruncated,
                    queueTruncated,
                    unvisitedUrls,
                    List.of());
        }

        public CrawlResult(
                List<CrawlEntry> entries,
                int remainingUrls,
                List<URI> robotsSkipped,
                String robotsError) {
            this(
                    entries,
                    remainingUrls,
                    robotsSkipped,
                    robotsError,
                    entries.size() + remainingUrls + robotsSkipped.size(),
                    false,
                    false,
                    List.of());
        }
    }

    public record CrawlEntry(URI url, PageInspection page, String fetchError) {}
}
