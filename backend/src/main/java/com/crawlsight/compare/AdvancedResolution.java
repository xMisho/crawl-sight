package com.crawlsight.compare;

import com.crawlsight.Cancellation;
import com.crawlsight.analysis.AdvancedAudit;
import com.crawlsight.analysis.Indexability;
import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.model.SeoFinding.Key;

import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.HashSet;

final class AdvancedResolution {
    private AdvancedResolution() {}

    static AdvancedAudit.Rule rule(String id) {
        try {
            return AdvancedAudit.Rule.valueOf(id);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    static boolean verifies(AdvancedAudit.Rule rule, Key key, AuditSnapshot snapshot) {
        URI source = key.source();
        var coverage = snapshot.coverage();
        var html = coverage.successfulHtml(source);
        var metrics = html == null ? null : html.path("contentMetrics");
        var limits = snapshot.metadataThresholds();
        try {
            return switch (rule) {
                case SHORT_TITLE ->
                        limits != null
                                && lengthWithin(
                                        metrics,
                                        "titleLength",
                                        limits.minTitle(),
                                        Integer.MAX_VALUE);
                case LONG_TITLE ->
                        limits != null
                                && lengthWithin(metrics, "titleLength", 0, limits.maxTitle());
                case SHORT_META_DESCRIPTION ->
                        limits != null
                                && lengthWithin(
                                        metrics,
                                        "descriptionLength",
                                        limits.minDescription(),
                                        Integer.MAX_VALUE);
                case LONG_META_DESCRIPTION ->
                        limits != null
                                && lengthWithin(
                                        metrics, "descriptionLength", 0, limits.maxDescription());
                case MULTIPLE_TITLES -> number(metrics, "titleCount", 1, 1);
                case MULTIPLE_META_DESCRIPTIONS -> number(metrics, "descriptionCount", 1, 1);
                case POTENTIALLY_THIN_CONTENT ->
                        number(metrics, "wordCount", 100, Integer.MAX_VALUE);
                case IMAGE_MISSING_ALT -> number(metrics, "missingAltCount", 0, 0);
                case MISSING_HTML_LANGUAGE -> languagePresent(metrics);
                case INVALID_HTML_LANGUAGE ->
                        languagePresent(metrics)
                                && metrics.has("languageProblem")
                                && metrics.path("languageProblem").isNull();
                case POTENTIAL_SOFT_404 ->
                        status(coverage.observation(source)) == 404
                                || status(coverage.observation(source)) == 410
                                || number(metrics, "wordCount", 100, Integer.MAX_VALUE)
                                || metrics != null
                                        && metrics.path("soft404Indicator").isBoolean()
                                        && !metrics.path("soft404Indicator").asBoolean();
                case EXACT_DUPLICATE_CONTENT ->
                        differentContent(
                                metrics, coverage.successfulHtml(CrawlEvidence.url(key.target())));
                case CANONICAL_TARGET_NOINDEX,
                        CANONICAL_TARGET_ROBOTS_BLOCKED,
                        INTERNAL_LINK_5XX,
                        HREFLANG_TARGET_NOINDEX,
                        HREFLANG_CANONICAL_CONFLICT ->
                        relationResolved(rule, key, coverage, html);
                case CANONICAL_CHAIN -> pathResolved(source, coverage, true, true);
                case CANONICAL_LOOP -> pathResolved(source, coverage, true, false);
                case REDIRECT_CHAIN -> pathResolved(source, coverage, false, true);
                case REDIRECT_LOOP -> pathResolved(source, coverage, false, false);
            };
        } catch (IllegalArgumentException malformedEvidence) {
            return false;
        }
    }

    private static boolean lengthWithin(JsonNode metrics, String field, int min, int max) {
        return number(metrics, field, Math.max(min, 1), max);
    }

    private static boolean number(JsonNode metrics, String field, int min, int max) {
        if (metrics == null) return false;
        var value = metrics.path(field);
        return value.isIntegralNumber() && value.asLong() >= min && value.asLong() <= max;
    }

    private static boolean languagePresent(JsonNode metrics) {
        return metrics != null
                && metrics.path("language").isString()
                && !metrics.path("language").asString().isBlank();
    }

    private static boolean differentContent(JsonNode source, JsonNode target) {
        if (source == null || target == null) return false;
        var a = source.path("fingerprint");
        var b = target.path("contentMetrics").path("fingerprint");
        return a.isString() && b.isString() && !a.asString().equals(b.asString());
    }

    private static boolean relationResolved(
            AdvancedAudit.Rule rule, Key key, CrawlEvidence coverage, JsonNode html) {
        if (html == null) return false;
        URI target = CrawlEvidence.url(key.target());
        boolean present =
                switch (rule) {
                    case HREFLANG_TARGET_NOINDEX, HREFLANG_CANONICAL_CONFLICT ->
                            hasHreflang(html.path("hreflang"), target, key.qualifier());
                    case INTERNAL_LINK_5XX -> hasUrl(html.path("internalLinks"), target);
                    default -> hasUrl(html.path("canonicalDestinations"), target);
                };
        if (!present) return true;
        int status = status(coverage.observation(target));
        return switch (rule) {
            case INTERNAL_LINK_5XX -> status > 0 && (status < 500 || status >= 600);
            case CANONICAL_TARGET_ROBOTS_BLOCKED -> status > 0;
            case HREFLANG_CANONICAL_CONFLICT -> {
                var observed = coverage.successfulHtml(target);
                if (observed == null) yield false;
                var destinations = observed.path("canonicalDestinations");
                yield destinations.isArray()
                        && (destinations.isEmpty()
                                || destinations.size() == 1
                                        && hasUrl(
                                                destinations, CrawlUrls.canonicalIdentity(target)));
            }
            default -> noNoindex(target, coverage);
        };
    }

    private static boolean noNoindex(URI target, CrawlEvidence coverage) {
        if (!coverage.successfulResponse(target)) return false;
        var html = coverage.successfulHtml(target);
        var row = coverage.observation(target);
        var tags = html == null ? row.path("xRobotsTags") : html.path("xRobotsTags");
        var meta = html == null ? java.util.List.<String>of() : texts(html.path("metaRobots"));
        return !Indexability.directives(meta, texts(tags)).noindex();
    }

    private static boolean pathResolved(
            URI source, CrawlEvidence coverage, boolean canonical, boolean chain) {
        var visited = new HashSet<URI>();
        URI cursor = source;
        for (int hops = 0; hops <= AdvancedAudit.MAX_HOPS && visited.add(cursor); hops++) {
            Cancellation.check();
            if (canonical) {
                var html = coverage.successfulHtml(cursor);
                if (html == null) return false;
                var targets = texts(html.path("canonicalDestinations"));
                if (targets.isEmpty()
                        || targets.size() == 1
                                && CrawlEvidence.url(targets.getFirst())
                                        .equals(CrawlUrls.canonicalIdentity(cursor))) {
                    return !chain || hops < 2;
                }
                if (targets.size() != 1) return false;
                cursor = CrawlEvidence.url(targets.getFirst());
            } else {
                var row = coverage.observation(cursor);
                int status = status(row);
                if (status == 0) return false;
                if (!CrawlUrls.isRedirect(status)) return !chain || hops < 2;
                var target = row.path("effectiveRedirectTarget");
                if (!target.isString()) target = row.path("redirectLocation").path("resolvedUrl");
                if (!target.isString()) return false;
                cursor = CrawlEvidence.url(target.asString());
            }
        }
        return false;
    }

    private static int status(JsonNode row) {
        return row != null
                        && "FETCHED".equals(row.path("state").asString(""))
                        && row.path("statusCode").isIntegralNumber()
                ? row.path("statusCode").asInt()
                : 0;
    }

    private static boolean hasHreflang(JsonNode rows, URI target, String language) {
        if (!rows.isArray()) throw new IllegalArgumentException("Missing hreflang evidence.");
        boolean present = false;
        for (var row : rows) {
            var name = row.path("language");
            var url = row.path("target");
            if (!name.isString() || !url.isString())
                throw new IllegalArgumentException("Incomplete hreflang evidence.");
            present |=
                    name.asString().equalsIgnoreCase(language)
                            && CrawlEvidence.url(url.asString()).equals(target);
        }
        return present;
    }

    private static boolean hasUrl(JsonNode rows, URI target) {
        boolean present = false;
        for (String url : texts(rows)) present |= CrawlEvidence.url(url).equals(target);
        return present;
    }

    private static java.util.List<String> texts(JsonNode rows) {
        if (!rows.isArray() || rows.values().stream().anyMatch(row -> !row.isString())) {
            throw new IllegalArgumentException("Missing or incomplete page evidence.");
        }
        return rows.values().stream().map(JsonNode::asString).toList();
    }
}
