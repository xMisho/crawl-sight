package com.crawlsight;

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

@Component
public class SiteCrawler {
    private static final Duration DEFAULT_DELAY = Duration.ofSeconds(1);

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
        if (delay.isZero() || delay.isNegative()) {
            throw new IllegalArgumentException("The request delay must be positive.");
        }
        if (maxPages < 1) {
            throw new IllegalArgumentException("The page limit must be a positive integer.");
        }
        if (!CrawlUrls.isHttpUrlWithoutCredentials(startUrl)) {
            throw new IllegalArgumentException("Enter an absolute HTTP or HTTPS URL without credentials.");
        }

        URI seed = CrawlUrls.normalize(startUrl);
        RobotsPolicy robots = RobotsPolicy.load(fetcher, seed);
        RequestPacer pacer = new RequestPacer(delay);
        pacer.requestCompleted();

        Queue<URI> pending = new ArrayDeque<>();
        Set<URI> discovered = new HashSet<>();
        List<CrawlEntry> entries = new ArrayList<>();
        List<URI> robotsSkipped = new ArrayList<>();
        pending.add(seed);
        discovered.add(seed);

        while (!pending.isEmpty() && entries.size() < maxPages) {
            URI url = pending.remove();
            if (!robots.allows(url)) {
                robotsSkipped.add(url);
                continue;
            }
            pacer.awaitNextRequest();
            try {
                PageInspection page = inspector.inspect(url);
                entries.add(new CrawlEntry(url, page, null));
                if (page.statusCode() >= 200 && page.statusCode() < 300) {
                    for (String link : page.internalLinks()) {
                        URI target = CrawlUrls.normalize(URI.create(link));
                        if (discovered.add(target)) {
                            pending.add(target);
                        }
                    }
                }
            } catch (IOException exception) {
                String message = exception.getMessage();
                entries.add(new CrawlEntry(url, null, message == null
                        ? exception.getClass().getSimpleName() : message));
            } finally {
                pacer.requestCompleted();
            }
        }

        return new CrawlResult(List.copyOf(entries), pending.size(), List.copyOf(robotsSkipped), robots.error());
    }

    public record CrawlResult(List<CrawlEntry> entries, int remainingUrls,
                              List<URI> robotsSkipped, String robotsError) {}

    public record CrawlEntry(URI url, PageInspection page, String fetchError) {}
}
