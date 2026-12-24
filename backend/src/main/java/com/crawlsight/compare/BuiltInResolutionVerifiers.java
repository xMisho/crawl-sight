package com.crawlsight.compare;

import static java.util.Map.entry;

import com.crawlsight.analysis.ConflictingCanonicals;
import com.crawlsight.analysis.DestinationHealth;
import com.crawlsight.analysis.DuplicatePageTitles;
import com.crawlsight.analysis.HreflangDeclarations;
import com.crawlsight.analysis.Indexability;
import com.crawlsight.analysis.OnPageElements;
import com.crawlsight.model.PageInspection.Hreflang;
import com.crawlsight.model.SeoFinding.Key;

import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

final class BuiltInResolutionVerifiers {
    private BuiltInResolutionVerifiers() {}

    static final Map<String, ResolutionVerifier> ALL =
            Map.ofEntries(
                    entry(
                            Indexability.NOINDEX,
                            indexabilityVerifier(directives -> !directives.noindex())),
                    entry(
                            Indexability.CONFLICT,
                            indexabilityVerifier(directives -> !directives.conflicting())),
                    entry(
                            HreflangDeclarations.MISSING_SELF,
                            (finding, after) ->
                                    hreflangResolved(
                                            finding.key(),
                                            after,
                                            declarations ->
                                                    !HreflangDeclarations.missingSelfReference(
                                                            finding.key().source(), declarations))),
                    entry(
                            HreflangDeclarations.CONFLICT,
                            (finding, after) ->
                                    hreflangResolved(
                                            finding.key(),
                                            after,
                                            declarations -> {
                                                var targets =
                                                        HreflangDeclarations.destinationsByLanguage(
                                                                        declarations)
                                                                .get(finding.key().qualifier());
                                                return targets == null || targets.size() <= 1;
                                            })),
                    entry(
                            DestinationHealth.CANONICAL_ERROR,
                            destinationVerifier("canonicalDestinations")),
                    entry(
                            DestinationHealth.CANONICAL_REDIRECT,
                            destinationVerifier("canonicalDestinations")),
                    entry(
                            DestinationHealth.HREFLANG_ERROR,
                            (finding, after) -> {
                                Key key = finding.key();
                                URI target = CrawlEvidence.url(key.target());
                                return hreflangResolved(
                                        key,
                                        after,
                                        declarations ->
                                                declarations.stream()
                                                                .noneMatch(
                                                                        declaration ->
                                                                                declaration
                                                                                                .target()
                                                                                                .equals(
                                                                                                        target)
                                                                                        && declaration
                                                                                                .language()
                                                                                                .equalsIgnoreCase(
                                                                                                        key
                                                                                                                .qualifier()))
                                                        || after.successfulResponse(target));
                            }),
                    entry(DestinationHealth.LINK_REDIRECT, destinationVerifier("internalLinks")),
                    entry(
                            ConflictingCanonicals.RULE_ID,
                            (finding, after) ->
                                    canonicalConflictResolved(
                                            after.successfulHtml(finding.key().source()))),
                    entry(
                            DuplicatePageTitles.RULE_ID,
                            (finding, after) -> duplicateTextResolved(finding, after, "title")),
                    entry(
                            OnPageElements.DUPLICATE_META_DESCRIPTION,
                            (finding, after) ->
                                    duplicateTextResolved(finding, after, "metaDescription")),
                    entry(
                            OnPageElements.MISSING_META_DESCRIPTION,
                            pageVerifier(
                                    html ->
                                            html.path("metaDescription").isString()
                                                    && !html.path("metaDescription")
                                                            .asString()
                                                            .isBlank())),
                    entry(
                            OnPageElements.MISSING_H1,
                            pageVerifier(
                                    html ->
                                            textArray(html.path("h1Headings"))
                                                    && !html.path("h1Headings").isEmpty())),
                    entry(
                            OnPageElements.MULTIPLE_H1,
                            pageVerifier(
                                    html ->
                                            textArray(html.path("h1Headings"))
                                                    && html.path("h1Headings").size() <= 1)),
                    entry(
                            OnPageElements.MISSING_CANONICAL,
                            pageVerifier(
                                    html ->
                                            contains(
                                                            html.path("canonicalDeclarations"),
                                                            declaration ->
                                                                    declaration
                                                                            .path("rawValue")
                                                                            .isString())
                                                    == Match.PRESENT)),
                    entry(
                            "MISSING_PAGE_TITLE",
                            (finding, after) -> {
                                JsonNode html = after.successfulHtml(finding.key().source());
                                return html != null
                                        && html.path("title").isString()
                                        && !html.path("title").asString().isBlank();
                            }),
                    entry(
                            "BROKEN_INTERNAL_LINK",
                            (finding, after) -> {
                                Key key = finding.key();
                                JsonNode html = after.successfulHtml(key.source());
                                return html != null
                                        && brokenLinkResolved(
                                                html, CrawlEvidence.url(key.target()), after);
                            }),
                    entry(
                            "HREFLANG_RECIPROCITY",
                            (finding, after) -> {
                                Key key = finding.key();
                                JsonNode html = after.successfulHtml(key.source());
                                return html != null
                                        && reciprocityResolved(
                                                key, html, CrawlEvidence.url(key.target()), after);
                            }),
                    entry(
                            "INVALID_HREFLANG",
                            (finding, after) -> {
                                Key key = finding.key();
                                JsonNode html = after.successfulHtml(key.source());
                                return html != null
                                        && contains(
                                                        html.path("invalidHreflang"),
                                                        declaration -> {
                                                            if (!declaration
                                                                            .path("language")
                                                                            .isString()
                                                                    || !declaration
                                                                            .path("href")
                                                                            .isString()) {
                                                                throw new IllegalArgumentException(
                                                                        "Incomplete invalid"
                                                                                + " hreflang"
                                                                                + " evidence.");
                                                            }
                                                            return declaration
                                                                            .path("language")
                                                                            .asString()
                                                                            .equals(key.qualifier())
                                                                    && declaration
                                                                            .path("href")
                                                                            .asString()
                                                                            .equals(key.target());
                                                        })
                                                == Match.ABSENT;
                            }));

    private static ResolutionVerifier indexabilityVerifier(
            Predicate<Indexability.Directives> confirms) {
        return pageVerifier(
                html -> {
                    JsonNode meta = html.path("metaRobots");
                    JsonNode tags = html.path("xRobotsTags");
                    return textArray(meta)
                            && textArray(tags)
                            && confirms.test(
                                    Indexability.directives(
                                            meta.values().stream().map(JsonNode::asString).toList(),
                                            tags.values().stream()
                                                    .map(JsonNode::asString)
                                                    .toList()));
                });
    }

    private static boolean hreflangResolved(
            Key key, CrawlEvidence after, Predicate<List<Hreflang>> confirms) {
        JsonNode html = after.successfulHtml(key.source());
        if (html == null || !html.path("hreflang").isArray()) return false;
        List<Hreflang> declarations = new ArrayList<>();
        try {
            for (JsonNode declaration : html.path("hreflang")) {
                JsonNode language = declaration.path("language");
                if (!language.isString() || language.asString().isBlank()) return false;
                declarations.add(new Hreflang(language.asString(), alternateTarget(declaration)));
            }
        } catch (IllegalArgumentException exception) {
            return false;
        }
        return confirms.test(declarations);
    }

    private static ResolutionVerifier destinationVerifier(String field) {
        return (finding, after) -> {
            Key key = finding.key();
            URI target = CrawlEvidence.url(key.target());
            JsonNode html = after.successfulHtml(key.source());
            if (html == null) return false;
            Match reference =
                    contains(
                            html.path(field),
                            value -> CrawlEvidence.url(value.asString("")).equals(target));
            return reference == Match.ABSENT
                    || (reference == Match.PRESENT && after.successfulResponse(target));
        };
    }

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

    private static boolean duplicateTextResolved(
            ResolutionVerifier.PriorFinding finding, CrawlEvidence after, String field) {
        JsonNode urls = finding.evidence().path("urls");
        if (!urls.isArray() || urls.size() < 2 || finding.key().qualifier().isBlank()) {
            return false;
        }
        var inspected = new HashSet<URI>();
        int matchingValues = 0;
        try {
            for (JsonNode value : urls) {
                URI url = CrawlEvidence.url(value.asString(""));
                JsonNode html = after.successfulHtml(url);
                if (!url.resolve("/").equals(finding.key().source())
                        || !inspected.add(url)
                        || html == null
                        || !html.path(field).isString()) {
                    return false;
                }
                if (html.path(field).asString().equals(finding.key().qualifier())) {
                    matchingValues++;
                }
            }
        } catch (IllegalArgumentException exception) {
            return false;
        }
        return matchingValues <= 1;
    }

    private static ResolutionVerifier pageVerifier(Predicate<JsonNode> confirms) {
        return (finding, after) -> {
            JsonNode html = after.successfulHtml(finding.key().source());
            return html != null && confirms.test(html);
        };
    }

    private static boolean textArray(JsonNode values) {
        return values.isArray() && values.values().stream().allMatch(JsonNode::isString);
    }

    private static boolean brokenLinkResolved(JsonNode source, URI target, CrawlEvidence after) {
        Match link =
                contains(
                        source.path("internalLinks"),
                        url -> CrawlEvidence.url(url.asString("")).equals(target));
        return link == Match.ABSENT || (link == Match.PRESENT && after.successfulResponse(target));
    }

    private static boolean reciprocityResolved(
            Key key, JsonNode source, URI target, CrawlEvidence after) {
        Match alternate =
                contains(
                        source.path("hreflang"),
                        declaration -> {
                            if (!declaration.path("language").isString()) {
                                throw new IllegalArgumentException("Incomplete hreflang evidence.");
                            }
                            return alternateTarget(declaration).equals(target)
                                    && declaration
                                            .path("language")
                                            .asString()
                                            .toLowerCase(Locale.ROOT)
                                            .equals(key.qualifier());
                        });
        if (alternate == Match.ABSENT) {
            return true;
        }
        JsonNode targetHtml = after.successfulHtml(target);
        return alternate == Match.PRESENT
                && targetHtml != null
                && contains(
                                targetHtml.path("hreflang"),
                                declaration -> alternateTarget(declaration).equals(key.source()))
                        == Match.PRESENT;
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

    private enum Match {
        PRESENT,
        ABSENT,
        UNKNOWN
    }
}
