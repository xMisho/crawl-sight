package com.crawlsight.crawler;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.SiteCrawler.CrawlEntry;

import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record SitemapCoverage(
        int sitemapsDiscovered,
        long sitemapsProcessed,
        int totalUrls,
        int uniqueUrls,
        long successfullyCrawledUrls,
        long invalidUrls,
        long excludedUrls,
        List<URI> sitemapOnlyUrls,
        List<URI> linkedUrlsMissingFromSitemaps,
        List<URI> potentialOrphanCandidates,
        boolean incomplete,
        boolean discoveryIncomplete,
        List<SitemapDiscovery.Document> documents,
        List<UrlEvidence> urls) {

    public record UrlEvidence(
            SitemapDiscovery.Entry declaration,
            String outcome,
            Integer statusCode,
            boolean seed,
            boolean internallyLinked,
            boolean admittedFromSitemap) {}

    static SitemapCoverage summarize(
            SitemapDiscovery.Result discovery,
            List<CrawlEntry> entries,
            List<URI> seeds,
            Set<URI> admitted,
            Map<URI, String> frontierExclusions,
            List<URI> robotsSkipped,
            CrawlScope.Rules rules,
            int linkLimit,
            boolean incomplete) {
        var eligible = new HashSet<URI>();
        for (var entry : discovery.entries()) {
            if (entry.exclusion() == null) eligible.add(entry.url());
        }
        var fetched = new HashMap<URI, CrawlEntry>();
        var linked = new LinkedHashSet<URI>();
        for (var entry : entries) {
            Cancellation.check();
            fetched.put(entry.url(), entry);
            if (entry.page() != null
                    && entry.page().statusCode() >= 200
                    && entry.page().statusCode() < 300) {
                for (String link : entry.page().internalLinks()) {
                    Cancellation.check();
                    URI target = rules.normalize(URI.create(link));
                    if (!target.equals(entry.url()) && rules.rejection(target, 0) == null) {
                        if (linked.size() < linkLimit || eligible.contains(target))
                            linked.add(target);
                        else if (!linked.contains(target)) incomplete = true;
                    }
                }
            }
        }
        var listed = new LinkedHashSet<URI>();
        var successful = new HashSet<URI>();
        var robots = new HashSet<>(robotsSkipped);
        var seedSet = new HashSet<>(seeds);
        var urls = new java.util.ArrayList<UrlEvidence>();
        for (var declaration : discovery.entries()) {
            Cancellation.check();
            URI url = declaration.url();
            if (url != null) listed.add(url);
            var observation = fetched.get(url);
            Integer status =
                    observation == null || observation.page() == null
                            ? null
                            : observation.page().statusCode();
            String outcome = declaration.exclusion();
            if (outcome == null) {
                if (status != null) {
                    outcome = "FETCHED";
                    if (status >= 200 && status < 300) successful.add(url);
                } else if (observation != null) outcome = "FETCH_ERROR";
                else if (robots.contains(url)) outcome = "ROBOTS_BLOCKED";
                else outcome = frontierExclusions.getOrDefault(url, "UNVERIFIED");
            }
            urls.add(
                    new UrlEvidence(
                            declaration,
                            outcome,
                            status,
                            seedSet.contains(url),
                            linked.contains(url),
                            admitted.contains(url)));
        }
        var sitemapOnly =
                listed.stream()
                        .filter(
                                url ->
                                        admitted.contains(url)
                                                && !linked.contains(url)
                                                && !seedSet.contains(url))
                        .toList();
        return new SitemapCoverage(
                (int)
                        discovery.documents().stream()
                                .filter(d -> !d.state().equals("ABSENT"))
                                .map(SitemapDiscovery.Document::url)
                                .filter(java.util.Objects::nonNull)
                                .distinct()
                                .count(),
                discovery.documents().stream().filter(d -> d.state().equals("PROCESSED")).count(),
                urls.size(),
                listed.size(),
                successful.size(),
                urls.stream().filter(e -> e.outcome().equals("INVALID")).count(),
                urls.stream()
                        .filter(
                                e ->
                                        e.declaration().exclusion() != null
                                                        && !e.outcome().equals("INVALID")
                                                || e.outcome().equals("QUERY_VARIANTS")
                                                || e.outcome().equals("DISCOVERY_LIMIT"))
                        .count(),
                sitemapOnly,
                linked.stream().filter(url -> !listed.contains(url)).toList(),
                sitemapOnly.stream().filter(successful::contains).toList(),
                incomplete
                        || discovery.incomplete()
                        || urls.stream().anyMatch(e -> !e.outcome().equals("FETCHED")),
                discovery.incomplete(),
                discovery.documents(),
                List.copyOf(urls));
    }
}
