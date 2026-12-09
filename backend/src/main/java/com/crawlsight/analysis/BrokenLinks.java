package com.crawlsight.analysis;

import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.crawler.SiteCrawler;
import com.crawlsight.model.SeoFinding;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class BrokenLinks {
    public static List<Finding> analyze(SiteCrawler.CrawlResult crawl) {
        Map<URI, Integer> brokenTargets = new HashMap<>();
        for (var entry : crawl.entries()) {
            if (entry.page() != null && (entry.page().statusCode() == 404 || entry.page().statusCode() == 410)) {
                brokenTargets.put(entry.url(), entry.page().statusCode());
            }
        }

        List<Finding> findings = new ArrayList<>();
        for (var entry : crawl.entries()) {
            var page = entry.page();
            if (page == null || !page.html() || page.statusCode() < 200 || page.statusCode() >= 300) {
                continue;
            }

            Set<URI> targets = new LinkedHashSet<>();
            for (String link : page.internalLinks()) {
                URI target = CrawlUrls.normalize(URI.create(link));
                if (brokenTargets.containsKey(target)) {
                    targets.add(target);
                }
            }
            for (URI target : targets) {
                findings.add(new Finding(entry.url(), target, brokenTargets.get(target)));
            }
        }
        return List.copyOf(findings);
    }

    public record Finding(URI source, URI target, int statusCode) implements SeoFinding {
        @Override
        public Key key() {
            return new Key(Rule.BROKEN_INTERNAL_LINK, source, target.toASCIIString(), "");
        }
    }
}
