package com.crawlsight.compare;

import com.crawlsight.analysis.ConflictingCanonicals;
import com.crawlsight.analysis.DuplicatePageTitles;
import com.crawlsight.model.SeoFinding.Key;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

final class BuiltInResolutionVerifiers {
    private BuiltInResolutionVerifiers() {}

    static final Map<String, ResolutionVerifier> ALL = Map.of(
            ConflictingCanonicals.RULE_ID, (finding, after) -> canonicalConflictResolved(
                    after.successfulHtml(finding.key().source())),
            DuplicatePageTitles.RULE_ID, BuiltInResolutionVerifiers::duplicateTitleResolved,
            "MISSING_PAGE_TITLE", (finding, after) -> {
                JsonNode html = after.successfulHtml(finding.key().source());
                return html != null && html.path("title").isString() && !html.path("title").asString().isBlank();
            },
            "BROKEN_INTERNAL_LINK", (finding, after) -> {
                Key key = finding.key();
                JsonNode html = after.successfulHtml(key.source());
                return html != null && brokenLinkResolved(html, CrawlEvidence.url(key.target()), after);
            },
            "HREFLANG_RECIPROCITY", (finding, after) -> {
                Key key = finding.key();
                JsonNode html = after.successfulHtml(key.source());
                return html != null && reciprocityResolved(key, html, CrawlEvidence.url(key.target()), after);
            },
            "INVALID_HREFLANG", (finding, after) -> {
                Key key = finding.key();
                JsonNode html = after.successfulHtml(key.source());
                return html != null && contains(html.path("invalidHreflang"), declaration -> {
                    if (!declaration.path("language").isString() || !declaration.path("href").isString()) {
                        throw new IllegalArgumentException("Incomplete invalid hreflang evidence.");
                    }
                    return declaration.path("language").asString().equals(key.qualifier())
                            && declaration.path("href").asString().equals(key.target());
                }) == Match.ABSENT;
            });

    private static boolean canonicalConflictResolved(JsonNode html) {
        if (html == null || !html.path("canonicalDestinations").isArray()) {
            return false;
        }
        var destinations = new HashSet<URI>();
        try {
            for (JsonNode destination : html.path("canonicalDestinations")) {
                destinations.add(CrawlEvidence.url(destination.asString("")));
            }
        } catch (IllegalArgumentException exception) {
            return false;
        }
        return destinations.size() <= 1;
    }

    private static boolean duplicateTitleResolved(ResolutionVerifier.PriorFinding finding, CrawlEvidence after) {
        JsonNode urls = finding.evidence().path("urls");
        if (!urls.isArray() || urls.size() < 2 || finding.key().qualifier().isBlank()) {
            return false;
        }
        var inspected = new HashSet<URI>();
        int matchingTitles = 0;
        try {
            for (JsonNode value : urls) {
                URI url = CrawlEvidence.url(value.asString(""));
                JsonNode html = after.successfulHtml(url);
                if (!url.resolve("/").equals(finding.key().source()) || !inspected.add(url)
                        || html == null || !html.path("title").isString()) {
                    return false;
                }
                if (html.path("title").asString().equals(finding.key().qualifier())) {
                    matchingTitles++;
                }
            }
        } catch (IllegalArgumentException exception) {
            return false;
        }
        return matchingTitles <= 1;
    }

    private static boolean brokenLinkResolved(JsonNode source, URI target, CrawlEvidence after) {
        Match link = contains(source.path("internalLinks"), url -> CrawlEvidence.url(url.asString("")).equals(target));
        return link == Match.ABSENT || (link == Match.PRESENT && after.successfulResponse(target));
    }

    private static boolean reciprocityResolved(Key key, JsonNode source, URI target, CrawlEvidence after) {
        Match alternate = contains(source.path("hreflang"), declaration -> {
            if (!declaration.path("language").isString()) {
                throw new IllegalArgumentException("Incomplete hreflang evidence.");
            }
            return alternateTarget(declaration).equals(target)
                    && declaration.path("language").asString().toLowerCase(Locale.ROOT).equals(key.qualifier());
        });
        if (alternate == Match.ABSENT) {
            return true;
        }
        JsonNode targetHtml = after.successfulHtml(target);
        return alternate == Match.PRESENT && targetHtml != null
                && contains(targetHtml.path("hreflang"), declaration ->
                        alternateTarget(declaration).equals(key.source())) == Match.PRESENT;
    }

    private static URI alternateTarget(JsonNode declaration) {
        return CrawlEvidence.url(declaration.path("target").asString(""));
    }

    private static Match contains(JsonNode values, Predicate<JsonNode> matches) {
        if (!values.isArray()) {
            return Match.UNKNOWN;
        }
        try {
            for (JsonNode value : values) {
                if (matches.test(value)) {
                    return Match.PRESENT;
                }
            }
            return Match.ABSENT;
        } catch (IllegalArgumentException exception) {
            return Match.UNKNOWN;
        }
    }

    private enum Match { PRESENT, ABSENT, UNKNOWN }
}
