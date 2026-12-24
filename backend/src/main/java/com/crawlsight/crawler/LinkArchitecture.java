package com.crawlsight.crawler;

import com.crawlsight.Cancellation;
import com.crawlsight.model.PageInspection.Anchor;
import com.crawlsight.model.PageInspection.InternalLink;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public record LinkArchitecture(
        List<URI> seeds,
        int depthThreshold,
        boolean truncated,
        boolean incomplete,
        Map<Integer, Integer> depthDistribution,
        Summary summary,
        List<Page> pages,
        List<Edge> edges) {
    static final int MAX_EDGES = 4_000;
    private static final int MAX_PAGES = 10_000;

    public record Summary(
            int observedUrls,
            int reachableUrls,
            int distinctEdges,
            long occurrences,
            long potentialOrphans,
            long insufficientOrphanEvidence) {}

    public record Page(
            URI url,
            boolean inspected,
            Integer depth,
            int incomingPages,
            long incomingOccurrences,
            int outgoingTargets,
            long outgoingOccurrences,
            String orphanAssessment) {}

    public record Edge(
            URI source,
            URI target,
            long occurrences,
            long emptyOccurrences,
            List<Anchor> anchors) {}

    static LinkArchitecture build(
            List<SiteCrawler.CrawlEntry> entries,
            List<URI> seeds,
            CrawlScope.Rules rules,
            SitemapCoverage sitemap,
            boolean incomplete,
            int threshold) {
        var graph = new LinkedHashMap<URI, Node>();
        var sitemapUrls = new HashSet<URI>();
        boolean truncated = false;
        if (sitemap != null) {
            incomplete |= sitemap.incomplete();
            for (var row : sitemap.urls()) {
                Cancellation.check();
                if (row.declaration().exclusion() == null) sitemapUrls.add(row.declaration().url());
            }
        }
        for (URI seed : seeds) node(graph, seed);
        int edgeCount = 0;
        for (var entry : entries) {
            Cancellation.check();
            var source = node(graph, entry.url());
            if (source == null) {
                truncated = true;
                continue;
            }
            var page = entry.page();
            if (page == null || page.statusCode() >= 500) incomplete = true;
            if (page == null || !page.html() || page.statusCode() < 200 || page.statusCode() >= 300)
                continue;
            var links = page.linkObservations();
            if (links == null) {
                incomplete = true;
                continue;
            }
            source.inspected = true;
            truncated |= links.truncated();
            for (var observation : links.links()) {
                Cancellation.check();
                var targetUrl = rules.observedTarget(observation.target());
                var edge = source.outgoing.get(targetUrl);
                if (edge == null) {
                    var target = edgeCount < MAX_EDGES ? node(graph, targetUrl) : null;
                    if (target == null) {
                        truncated = true;
                        continue;
                    }
                    edge = new EdgeCount(target);
                    source.outgoing.put(targetUrl, edge);
                    edgeCount++;
                    if (target != source) target.incomingPages++;
                }
                edge.add(observation);
                source.outgoingOccurrences += observation.occurrences();
                if (edge.target != source)
                    edge.target.incomingOccurrences += observation.occurrences();
            }
        }
        for (var row : sitemap == null ? List.<SitemapCoverage.UrlEvidence>of() : sitemap.urls()) {
            Cancellation.check();
            if (row.declaration().exclusion() == null
                    && node(graph, row.declaration().url()) == null) truncated = true;
        }
        var queue = new ArrayDeque<Node>();
        for (URI seed : seeds) {
            var root = graph.get(seed);
            if (root == null) continue;
            root.depth = 0;
            queue.add(root);
        }
        while (!queue.isEmpty()) {
            Cancellation.check();
            var source = queue.remove();
            for (var edge : source.outgoing.values()) {
                if (edge.target.depth != null) continue;
                edge.target.depth = source.depth + 1;
                queue.add(edge.target);
            }
        }

        incomplete |= truncated;
        var depthDistribution = new TreeMap<Integer, Integer>();
        var pages = new ArrayList<Page>();
        var edges = new ArrayList<Edge>(edgeCount);
        for (var source : graph.values()) {
            Cancellation.check();
            if (source.depth != null) depthDistribution.merge(source.depth, 1, Integer::sum);
            String orphan = null;
            if (sitemapUrls.contains(source.url)
                    && source.incomingPages == 0
                    && source.depth == null) {
                orphan =
                        incomplete || !source.inspected
                                ? "INSUFFICIENT_EVIDENCE"
                                : "POTENTIAL_ORPHAN";
            }
            pages.add(
                    new Page(
                            source.url,
                            source.inspected,
                            source.depth,
                            source.incomingPages,
                            source.incomingOccurrences,
                            source.outgoing.size(),
                            source.outgoingOccurrences,
                            orphan));
            for (var edge : source.outgoing.values()) {
                edges.add(
                        new Edge(
                                source.url,
                                edge.target.url,
                                edge.total,
                                edge.empty,
                                List.copyOf(edge.anchors)));
            }
        }
        var summary =
                new Summary(
                        pages.size(),
                        depthDistribution.values().stream().mapToInt(Integer::intValue).sum(),
                        edges.size(),
                        edges.stream().mapToLong(Edge::occurrences).sum(),
                        pages.stream()
                                .filter(page -> "POTENTIAL_ORPHAN".equals(page.orphanAssessment()))
                                .count(),
                        pages.stream()
                                .filter(
                                        page ->
                                                "INSUFFICIENT_EVIDENCE"
                                                        .equals(page.orphanAssessment()))
                                .count());
        return new LinkArchitecture(
                List.copyOf(seeds),
                threshold,
                truncated,
                incomplete,
                Map.copyOf(depthDistribution),
                summary,
                List.copyOf(pages),
                List.copyOf(edges));
    }

    private static Node node(Map<URI, Node> graph, URI url) {
        if (url == null || url.toString().length() > 1024) return null;
        var existing = graph.get(url);
        if (existing != null) return existing;
        if (graph.size() == MAX_PAGES) return null;
        var added = new Node(url);
        graph.put(url, added);
        return added;
    }

    private static final class Node {
        private final URI url;
        private final Map<URI, EdgeCount> outgoing = new LinkedHashMap<>();
        private boolean inspected;
        private Integer depth;
        private int incomingPages;
        private long incomingOccurrences;
        private long outgoingOccurrences;

        private Node(URI url) {
            this.url = url;
        }
    }

    private static final class EdgeCount {
        private final Node target;
        private long total;
        private long empty;
        private final List<Anchor> anchors = new ArrayList<>(2);

        private EdgeCount(Node target) {
            this.target = target;
        }

        private void add(InternalLink link) {
            total += link.occurrences();
            empty += link.emptyOccurrences();
            for (var anchor : link.anchors()) {
                if (anchors.size() < 2 && !anchors.contains(anchor)) anchors.add(anchor);
            }
        }
    }
}
