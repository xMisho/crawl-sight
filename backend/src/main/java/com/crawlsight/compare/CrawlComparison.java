package com.crawlsight.compare;

import com.crawlsight.model.SeoFinding.Key;

import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

public final class CrawlComparison {
    private static final CrawlComparison STANDARD =
            new CrawlComparison(BuiltInResolutionVerifiers.ALL);

    private final Map<String, ResolutionVerifier> verifiers;

    public CrawlComparison(Map<String, ResolutionVerifier> verifiers) {
        this.verifiers = Map.copyOf(verifiers);
    }

    public static CrawlComparison standard() {
        return STANDARD;
    }

    public Result compare(Path beforePath, Path afterPath) throws IOException {
        return compare(AuditSnapshot.read(beforePath), AuditSnapshot.read(afterPath));
    }

    public ComparisonReport compareWithEvidence(Path beforePath, Path afterPath)
            throws IOException {
        var before = AuditSnapshot.read(beforePath);
        var after = AuditSnapshot.read(afterPath);
        return ComparisonReport.from(compare(before, after), before, after);
    }

    public Result compare(JsonNode before, JsonNode after) {
        return compare(AuditSnapshot.fromJson(before), AuditSnapshot.fromJson(after));
    }

    public RegressionAnalysis analyzeRegression(JsonNode beforeReport, JsonNode afterReport) {
        var before = AuditSnapshot.fromJson(beforeReport);
        var after = AuditSnapshot.fromJson(afterReport);
        var result = compare(before, after);
        var confirmed =
                result.changes().stream()
                        .filter(
                                change ->
                                        change.status() == Status.NEW
                                                && result.originMismatch() == null)
                        .filter(
                                change -> {
                                    if (change.key().rule().startsWith("SITEMAP_")) {
                                        return before.compatibleSitemap(after)
                                                && before.verifiedSitemapEvidence(
                                                        after.findings().get(change.key()));
                                    }
                                    var architecture =
                                            ArchitectureEvidence.rule(change.key().rule());
                                    if (architecture != null)
                                        return before.architecture()
                                                        .compatible(after.architecture())
                                                && before.architecture()
                                                        .verifies(architecture, change.key());
                                    var advanced = AdvancedResolution.rule(change.key().rule());
                                    if (advanced != null)
                                        return sameAdvancedSettings(advanced, before, after)
                                                && AdvancedResolution.verifies(
                                                        advanced, change.key(), before);
                                    var verifier = verifiers.get(change.key().rule());
                                    var finding = after.findings().get(change.key());
                                    return verifier != null
                                            && verifier.confirmsResolution(
                                                    new ResolutionVerifier.PriorFinding(
                                                            change.key(), finding.evidence()),
                                                    before.coverage());
                                })
                        .map(Change::key)
                        .toList();
        var affectedUrls = new LinkedHashSet<URI>();
        for (var key : confirmed) {
            affectedUrls.add(key.source());
            if (!key.rule().equals("INVALID_HREFLANG")) addEvidenceUrl(affectedUrls, key.target());
            for (var url : after.findings().get(key).evidence().path("urls")) {
                if (url.isString()) addEvidenceUrl(affectedUrls, url.asString());
            }
        }
        return new RegressionAnalysis(
                result, confirmed, java.util.Collections.unmodifiableSet(affectedUrls));
    }

    private static void addEvidenceUrl(java.util.Set<URI> urls, String value) {
        if (value.isEmpty()) return;
        try {
            urls.add(CrawlEvidence.url(value));
        } catch (IllegalArgumentException ignored) {
            // Raw declarations remain available in their finding keys.
        }
    }

    public record RegressionAnalysis(
            Result comparison,
            List<Key> confirmedRegressionKeys,
            java.util.Set<URI> affectedUrls) {}

    private Result compare(AuditSnapshot before, AuditSnapshot after) {
        var keys = new LinkedHashSet<>(before.findings().keySet());
        keys.addAll(after.findings().keySet());

        List<Change> changes = new ArrayList<>();
        for (Key key : keys) {
            var earlier = before.findings().get(key);
            var later = after.findings().get(key);
            var advanced = AdvancedResolution.rule(key.rule());
            var architecture = ArchitectureEvidence.rule(key.rule());
            if (earlier != null && earlier.unverified()
                    || architecture != null
                            && earlier != null
                            && !before.architecture().compatible(after.architecture())
                    || key.rule().startsWith("SITEMAP_") && !before.compatibleSitemap(after)
                    || advanced != null && !sameAdvancedSettings(advanced, before, after)) {
                changes.add(change(Status.UNVERIFIED, later == null ? earlier : later));
            } else if (later != null) {
                Status status =
                        later.unverified()
                                ? Status.UNVERIFIED
                                : earlier == null ? Status.NEW : Status.STILL_PRESENT;
                changes.add(change(status, later));
            } else {
                var verifier = verifiers.get(key.rule());
                boolean resolved =
                        key.rule().startsWith("SITEMAP_")
                                ? after.verifiedSitemapEvidence(earlier)
                                : architecture != null
                                        ? after.architecture().verifies(architecture, key)
                                        : advanced != null
                                                ? AdvancedResolution.verifies(advanced, key, after)
                                                : verifier != null
                                                        && verifier.confirmsResolution(
                                                                new ResolutionVerifier.PriorFinding(
                                                                        key, earlier.evidence()),
                                                                after.coverage());
                changes.add(change(resolved ? Status.RESOLVED : Status.UNVERIFIED, earlier));
            }
        }
        changes.sort(
                Comparator.comparing(Change::status)
                        .thenComparing(change -> change.key().rule())
                        .thenComparing(change -> change.key().source().toASCIIString())
                        .thenComparing(change -> change.key().target())
                        .thenComparing(change -> change.key().qualifier()));
        OriginMismatch mismatch =
                before.startOrigin() != null
                                && after.startOrigin() != null
                                && !before.startOrigin().equals(after.startOrigin())
                        ? new OriginMismatch(before.startOrigin(), after.startOrigin())
                        : null;
        return new Result(List.copyOf(changes), mismatch);
    }

    private static boolean sameAdvancedSettings(
            com.crawlsight.analysis.AdvancedAudit.Rule rule,
            AuditSnapshot before,
            AuditSnapshot after) {
        return switch (rule) {
            case SHORT_TITLE, LONG_TITLE, SHORT_META_DESCRIPTION, LONG_META_DESCRIPTION ->
                    before.metadataThresholds() != null
                            && before.metadataThresholds().equals(after.metadataThresholds());
            default -> true;
        };
    }

    private static Change change(Status status, AuditSnapshot.Finding finding) {
        return new Change(
                status, finding.key(), finding.message(), finding.severity(), finding.category());
    }

    public enum Status {
        NEW("New"),
        STILL_PRESENT("Still present"),
        RESOLVED("Resolved"),
        UNVERIFIED("Unverified");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record Change(
            Status status, Key key, String message, String severity, String category) {}

    public record Result(List<Change> changes, OriginMismatch originMismatch) {}

    public record OriginMismatch(URI before, URI after) {}
}
