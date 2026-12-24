package com.crawlsight.compare;

import com.crawlsight.model.SeoFinding.Key;

import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public record ComparisonReport(CrawlComparison.Result result, List<ChangeEvidence> evidence) {
    static ComparisonReport from(
            CrawlComparison.Result result, AuditSnapshot before, AuditSnapshot after) {
        List<ChangeEvidence> evidence = new ArrayList<>();
        for (var change : result.changes()) {
            Key key = change.key();
            JsonNode earlier = findingEvidence(before, key);
            JsonNode later = findingEvidence(after, key);
            Set<URI> urls = new TreeSet<>();
            urls.add(key.source());
            // Some rule keys contain a raw declaration rather than a URL.
            if (!key.target().isEmpty() && !key.rule().equals("INVALID_HREFLANG"))
                addUrl(urls, key.target());
            addAffectedUrls(urls, earlier);
            addAffectedUrls(urls, later);
            evidence.add(
                    new ChangeEvidence(
                            change, side(before, earlier, urls), side(after, later, urls)));
        }
        return new ComparisonReport(result, List.copyOf(evidence));
    }

    private static JsonNode findingEvidence(AuditSnapshot snapshot, Key key) {
        var finding = snapshot.findings().get(key);
        return finding == null || finding.evidence().isMissingNode()
                ? snapshot.architecture().observation(key)
                : finding.evidence();
    }

    private static Side side(AuditSnapshot snapshot, JsonNode evidence, Set<URI> urls) {
        return new Side(
                snapshot.startOrigin(),
                evidence,
                urls.stream()
                        .map(url -> new Observation(url, snapshot.coverage().observation(url)))
                        .toList());
    }

    private static void addAffectedUrls(Set<URI> urls, JsonNode evidence) {
        if (evidence == null || !evidence.path("urls").isArray()) return;
        for (JsonNode url : evidence.path("urls")) {
            if (url.isString()) addUrl(urls, url.asString());
        }
    }

    private static void addUrl(Set<URI> urls, String value) {
        try {
            urls.add(CrawlEvidence.url(value));
        } catch (IllegalArgumentException ignored) {
            // The original value remains available in the finding key or evidence.
        }
    }

    public record ChangeEvidence(CrawlComparison.Change change, Side before, Side after) {}

    public record Side(URI origin, JsonNode findingEvidence, List<Observation> observations) {}

    public record Observation(URI url, JsonNode observation) {}
}
