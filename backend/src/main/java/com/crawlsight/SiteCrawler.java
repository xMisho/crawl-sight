package com.crawlsight;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;

@Component
public class SiteCrawler {
    private final PageInspector inspector;

    public SiteCrawler(PageInspector inspector) {
        this.inspector = inspector;
    }

    public CrawlResult crawl(URI startUrl, int maxPages) throws InterruptedException {
        if (maxPages < 1) {
            throw new IllegalArgumentException("The page limit must be a positive integer.");
        }
        if (!PageInspector.isHttpUrl(startUrl) || startUrl.getUserInfo() != null) {
            throw new IllegalArgumentException("Enter an absolute HTTP or HTTPS URL without credentials.");
        }

        URI seed = CrawlUrls.normalize(startUrl);
        Queue<URI> pending = new ArrayDeque<>();
        Set<URI> discovered = new HashSet<>();
        List<CrawlEntry> entries = new ArrayList<>();
        pending.add(seed);
        discovered.add(seed);

        while (!pending.isEmpty() && entries.size() < maxPages) {
            URI url = pending.remove();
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
            }
        }

        return new CrawlResult(List.copyOf(entries), pending.size());
    }

    public record CrawlResult(List<CrawlEntry> entries, int remainingUrls) {}

    public record CrawlEntry(URI url, PageInspection page, String fetchError) {}
}
