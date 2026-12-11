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

    public CrawlResult crawl(URI startUrl, int maxPages, Duration delay) throws InterruptedException {
        return crawl(startUrl, maxPages, delay, DEFAULT_DISCOVERY_LIMIT, DEFAULT_QUEUE_LIMIT);
    }

    public CrawlResult crawl(URI startUrl, int maxPages, Duration delay, int maxDiscovered, int maxPending)
            throws InterruptedException {
        validateLimits(maxPages, delay, maxDiscovered, maxPending);
        if (!CrawlUrls.isHttpUrlWithoutCredentials(startUrl)) {
            throw new IllegalArgumentException("Enter an absolute HTTP or HTTPS URL without credentials.");
        }

        URI seed = CrawlUrls.normalize(startUrl);
        try (var requests = fetcher.openSession(seed, delay)) {
            return crawl(seed, maxPages, maxDiscovered, maxPending, requests, ignored -> {});
        }
    }

    public CrawlResult crawlApproved(ApprovedDestination destination, int maxPages, Duration delay,
                                     int maxDiscovered, int maxPending) throws IOException, InterruptedException {
        return crawlApproved(destination, maxPages, delay, maxDiscovered, maxPending, ignored -> {});
    }

    public CrawlResult crawlApproved(ApprovedDestination destination, int maxPages, Duration delay,
                                     int maxDiscovered, int maxPending, Consumer<Progress> progress)
            throws IOException, InterruptedException {
        validateLimits(maxPages, delay, maxDiscovered, maxPending);
        checkCancelled();
        try (var requests = fetcher.openApprovedSession(destination, delay)) {
            return crawl(destination.url(), maxPages, maxDiscovered, maxPending, requests, progress);
        }
    }

    private static void validateLimits(int maxPages, Duration delay, int maxDiscovered, int maxPending) {
        if (maxDiscovered < 1) {
            throw new IllegalArgumentException("The discovery limit must be a positive integer.");
        }
        if (maxPending < 1) {
            throw new IllegalArgumentException("The pending queue limit must be a positive integer.");
        }
        if (delay.isZero() || delay.isNegative()) {
            throw new IllegalArgumentException("The request delay must be positive.");
        }
        if (maxPages < 1) {
            throw new IllegalArgumentException("The page limit must be a positive integer.");
        }
    }

    private CrawlResult crawl(URI seed, int maxPages, int maxDiscovered, int maxPending,
                              HttpFetcher.RequestSession requests, Consumer<Progress> progress)
            throws InterruptedException {
        checkCancelled();
        progress.accept(new Progress(0, 1, 1, 0));
        RobotsPolicy robots = RobotsPolicy.load(seed, requests);
        Queue<URI> pending = new ArrayDeque<>();
        Set<URI> discovered = new HashSet<>();
        List<CrawlEntry> entries = new ArrayList<>();
        List<URI> robotsSkipped = new ArrayList<>();
        boolean discoveryTruncated = false;
        boolean queueTruncated = false;
        pending.add(seed);
        discovered.add(seed);

        while (!pending.isEmpty() && entries.size() < maxPages) {
            checkCancelled();
            URI url = pending.remove();
            if (!robots.allows(url)) {
                robotsSkipped.add(url);
                progress.accept(new Progress(entries.size(), discovered.size(), pending.size(), robotsSkipped.size()));
                continue;
            }
            try {
                PageInspection page = inspector.inspect(url, requests);
                checkCancelled();
                entries.add(new CrawlEntry(url, page, null));
                if (page.statusCode() >= 200 && page.statusCode() < 300) {
                    for (String link : page.internalLinks()) {
                        checkCancelled();
                        URI target = CrawlUrls.normalize(URI.create(link));
                        if (discovered.contains(target)) {
                            continue;
                        }
                        if (discovered.size() == maxDiscovered) {
                            discoveryTruncated = true;
                            break;
                        }
                        if (pending.size() == maxPending) {
                            queueTruncated = true;
                            break;
                        }
                        discovered.add(target);
                        pending.add(target);
                    }
                }
            } catch (IOException exception) {
                String message = exception.getMessage();
                entries.add(new CrawlEntry(url, null, message == null
                        ? exception.getClass().getSimpleName() : message));
            }
            checkCancelled();
            progress.accept(new Progress(entries.size(), discovered.size(), pending.size(), robotsSkipped.size()));
        }

        checkCancelled();
        return new CrawlResult(List.copyOf(entries), pending.size(), List.copyOf(robotsSkipped),
                robots.error(), discovered.size(), discoveryTruncated, queueTruncated, List.copyOf(pending));
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
    }

    public record Progress(int attemptedPages, int discoveredUrls, int pendingUrls, int robotsSkipped) {}

    public record CrawlResult(List<CrawlEntry> entries, int remainingUrls,
                              List<URI> robotsSkipped, String robotsError,
                              int discoveredUrls, boolean discoveryTruncated, boolean queueTruncated,
                              List<URI> unvisitedUrls) {
        public CrawlResult(List<CrawlEntry> entries, int remainingUrls, List<URI> robotsSkipped,
                           String robotsError) {
            this(entries, remainingUrls, robotsSkipped, robotsError,
                    entries.size() + remainingUrls + robotsSkipped.size(), false, false, List.of());
        }
    }

    public record CrawlEntry(URI url, PageInspection page, String fetchError) {}
}
