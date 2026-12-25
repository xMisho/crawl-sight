package com.crawlsight.analysis;

import static com.crawlsight.analysis.AdvancedAudit.Rule.*;
import static com.crawlsight.model.SeoFinding.Severity.*;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.model.ContentMetrics;
import com.crawlsight.model.MetadataThresholds;
import com.crawlsight.model.PageInspection;
import com.crawlsight.model.SeoFinding;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@org.springframework.stereotype.Component
public final class AdvancedAudit {

    public static final int MAX_HOPS = 16;

    public enum Rule {
        SHORT_TITLE(INFO, "Review this short title and add descriptive context where useful."),
        LONG_TITLE(INFO, "Review this long title and move the most specific wording earlier."),
        SHORT_META_DESCRIPTION(
                INFO,
                "Review this short description and summarize the page more clearly if needed."),
        LONG_META_DESCRIPTION(
                INFO, "Review this long description and prioritize the most useful summary."),
        MULTIPLE_TITLES(MEDIUM, "Keep one descriptive title in the document head."),
        MULTIPLE_META_DESCRIPTIONS(MEDIUM, "Keep one meta description in the document head."),
        CANONICAL_TARGET_NOINDEX(
                HIGH, "Use an indexable canonical destination or resolve its noindex directive."),
        HREFLANG_TARGET_NOINDEX(
                HIGH, "Use an indexable hreflang destination or resolve its noindex directive."),
        CANONICAL_CHAIN(MEDIUM, "Point directly to the final canonical URL."),
        CANONICAL_LOOP(
                HIGH, "Choose a single canonical destination and remove circular declarations."),
        CANONICAL_TARGET_ROBOTS_BLOCKED(
                MEDIUM, "Review the robots.txt rule blocking the canonical destination."),
        HREFLANG_CANONICAL_CONFLICT(
                MEDIUM, "Align the hreflang alternate with its canonical destination."),
        EXACT_DUPLICATE_CONTENT(
                MEDIUM,
                "Compare the matching extracted text and review the full pages before consolidating"
                        + " them."),
        POTENTIALLY_THIN_CONTENT(
                INFO,
                "Review whether the small amount of visible content serves the page purpose."),
        IMAGE_MISSING_ALT(
                LOW,
                "Provide useful alt text for informative images and empty alt for decorative"
                        + " images."),
        MISSING_HTML_LANGUAGE(LOW, "Set the document language on the html element."),
        INVALID_HTML_LANGUAGE(
                LOW, "Replace the html language value with a well-formed language tag."),
        REDIRECT_CHAIN(MEDIUM, "Link directly to the observed final destination."),
        REDIRECT_LOOP(HIGH, "Remove circular HTTP redirects and return a final response."),
        INTERNAL_LINK_5XX(HIGH, "Fix the server error or update the internal link."),
        POTENTIAL_SOFT_404(
                INFO,
                "Review this successful response for a missing-page message and return an"
                        + " appropriate status if needed.");

        private final SeoFinding.Severity severity;
        private final String recommendation;

        Rule(SeoFinding.Severity severity, String recommendation) {
            this.severity = severity;
            this.recommendation = recommendation;
        }

        SeoRule.Descriptor descriptor() {
            return new SeoRule.Descriptor(
                    name(),
                    this == INTERNAL_LINK_5XX
                            ? SeoFinding.Category.INTERNAL_LINKS
                            : this == HREFLANG_TARGET_NOINDEX || this == HREFLANG_CANONICAL_CONFLICT
                                    ? SeoFinding.Category.INTERNATIONAL_SEO
                                    : SeoFinding.Category.ON_PAGE);
        }
    }

    List<Finding> evaluate(CrawlResult crawl, com.crawlsight.crawler.CrawlScope scope) {
        MetadataThresholds limits = scope.metadataThresholds();
        var pages = new LinkedHashMap<URI, PageInspection>();
        var blocked =
                new HashSet<>(crawl.robotsSkipped().stream().map(CrawlUrls::normalize).toList());
        for (var entry : crawl.entries()) {
            if (entry.page() != null) pages.put(CrawlUrls.normalize(entry.url()), entry.page());
        }
        if (pages.isEmpty()) return List.of();
        var urlRules = scope.rules(pages.keySet().iterator().next());
        var findings = new ArrayList<Finding>();
        var linkedAlternates = new HashSet<URI>();
        var fingerprints = new HashMap<String, List<URI>>();
        for (var entry : pages.entrySet()) {
            Cancellation.check();
            URI source = entry.getKey();
            PageInspection page = entry.getValue();
            if (CrawlUrls.isRedirect(page.statusCode())) {
                GraphPath path = trace(source, pages, false, urlRules);
                if (path.loop())
                    findings.add(
                            finding(
                                    REDIRECT_LOOP,
                                    source,
                                    Map.of("hops", path.hops(), "complete", true)));
                else if (path.complete() && path.hops().size() >= 2) {
                    findings.add(
                            finding(
                                    REDIRECT_CHAIN,
                                    source,
                                    Map.of("hops", path.hops(), "complete", true)));
                }
            }
            if (!success(page) || !page.html()) continue;
            ContentMetrics metrics = page.contentMetrics();
            if (metrics != null) {
                local(source, metrics, limits, findings);
                if (metrics.fingerprint() != null) {
                    fingerprints
                            .computeIfAbsent(metrics.fingerprint(), ignored -> new ArrayList<>())
                            .add(source);
                }
            }
            for (String value : page.canonicalDestinations()) {
                URI target = URI.create(value);
                var observed = pages.get(target);
                if (blocked.contains(target))
                    findings.add(
                            relation(
                                    CANONICAL_TARGET_ROBOTS_BLOCKED,
                                    source,
                                    target,
                                    "",
                                    Map.of("state", "SKIPPED_ROBOTS")));
                if (!source.equals(target) && noindex(observed))
                    findings.add(
                            relation(
                                    CANONICAL_TARGET_NOINDEX,
                                    source,
                                    target,
                                    "",
                                    directives(observed)));
            }
            var path = trace(source, pages, true, urlRules);
            if (path.loop())
                findings.add(
                        finding(
                                CANONICAL_LOOP,
                                source,
                                Map.of("hops", path.hops(), "complete", true)));
            else if (path.complete() && path.hops().size() >= 2) {
                findings.add(
                        finding(
                                CANONICAL_CHAIN,
                                source,
                                Map.of("hops", path.hops(), "complete", true)));
            }
            for (var alternate : page.hreflang()) {
                URI target = CrawlUrls.normalize(alternate.target());
                if (!source.equals(target)) {
                    linkedAlternates.add(source);
                    if (pages.containsKey(target)) linkedAlternates.add(target);
                }
                var observed = pages.get(target);
                if (noindex(observed))
                    findings.add(
                            relation(
                                    HREFLANG_TARGET_NOINDEX,
                                    source,
                                    target,
                                    alternate.language().toLowerCase(java.util.Locale.ROOT),
                                    directives(observed)));
                if (success(observed) && observed.html()) {
                    var canonicals = observed.canonicalDestinations();
                    if (canonicals.size() == 1
                            && !URI.create(canonicals.getFirst())
                                    .equals(CrawlUrls.canonicalIdentity(target))) {
                        findings.add(
                                relation(
                                        HREFLANG_CANONICAL_CONFLICT,
                                        source,
                                        target,
                                        alternate.language().toLowerCase(java.util.Locale.ROOT),
                                        Map.of("canonical", canonicals.getFirst())));
                    }
                }
            }
            var seenLinks = new HashSet<URI>();
            for (String link : page.internalLinks()) {
                Cancellation.check();
                URI target = CrawlUrls.normalize(URI.create(link));
                var observed = pages.get(target);
                if (seenLinks.add(target)
                        && observed != null
                        && observed.statusCode() >= 500
                        && observed.statusCode() < 600) {
                    findings.add(
                            relation(
                                    INTERNAL_LINK_5XX,
                                    source,
                                    target,
                                    "",
                                    Map.of("statusCode", observed.statusCode())));
                }
            }
        }
        // Incoming alternates can appear later in the crawl. Only suppress isolated self-links.
        findings.removeIf(
                f ->
                        f.rule() == HREFLANG_TARGET_NOINDEX
                                && f.source().equals(f.target())
                                && !linkedAlternates.contains(f.source()));
        for (var urls : fingerprints.values()) {
            if (urls.size() < 2) continue;
            urls.sort(URI::compareTo);
            URI first = urls.getFirst();
            for (URI duplicate : urls.subList(1, urls.size())) {
                Cancellation.check();
                findings.add(
                        relation(
                                EXACT_DUPLICATE_CONTENT,
                                duplicate,
                                first,
                                "",
                                Map.of(
                                        "fingerprint",
                                        pages.get(first).contentMetrics().fingerprint(),
                                        "urls",
                                        List.of(duplicate, first))));
            }
        }
        return findings;
    }

    private static void local(
            URI url, ContentMetrics data, MetadataThresholds limits, List<Finding> findings) {
        lengths(
                url,
                data.titleLength(),
                limits.minTitle(),
                limits.maxTitle(),
                SHORT_TITLE,
                LONG_TITLE,
                findings);
        lengths(
                url,
                data.descriptionLength(),
                limits.minDescription(),
                limits.maxDescription(),
                SHORT_META_DESCRIPTION,
                LONG_META_DESCRIPTION,
                findings);
        if (data.titleCount() > 1)
            findings.add(finding(MULTIPLE_TITLES, url, Map.of("count", data.titleCount())));
        if (data.descriptionCount() > 1)
            findings.add(
                    finding(
                            MULTIPLE_META_DESCRIPTIONS,
                            url,
                            Map.of("count", data.descriptionCount())));
        if (data.wordCount() < 100)
            findings.add(
                    finding(
                            POTENTIALLY_THIN_CONTENT,
                            url,
                            Map.of("wordCount", data.wordCount(), "threshold", 100)));
        if (data.missingAltCount() > 0)
            findings.add(
                    finding(
                            IMAGE_MISSING_ALT,
                            url,
                            Map.of(
                                    "count",
                                    data.missingAltCount(),
                                    "images",
                                    data.missingAltImages())));
        if (data.language() == null || data.language().isBlank()) {
            findings.add(finding(MISSING_HTML_LANGUAGE, url, Map.of("language", "")));
        } else if (data.languageProblem() != null) {
            findings.add(
                    finding(
                            INVALID_HTML_LANGUAGE,
                            url,
                            Map.of("language", data.language(), "reason", data.languageProblem())));
        }
        if (data.wordCount() < 100 && data.soft404Indicator()) {
            findings.add(
                    finding(
                            POTENTIAL_SOFT_404,
                            url,
                            Map.of(
                                    "wordCount",
                                    data.wordCount(),
                                    "titleOrHeadingIndicator",
                                    true)));
        }
    }

    private static void lengths(
            URI url,
            int length,
            int min,
            int max,
            Rule shortRule,
            Rule longRule,
            List<Finding> findings) {
        if (length > 0 && length < min)
            findings.add(finding(shortRule, url, Map.of("length", length, "threshold", min)));
        if (length > max)
            findings.add(finding(longRule, url, Map.of("length", length, "threshold", max)));
    }

    private static boolean success(PageInspection page) {
        return page != null && page.statusCode() >= 200 && page.statusCode() < 300;
    }

    private static boolean noindex(PageInspection page) {
        return success(page)
                && Indexability.directives(page.metaRobots(), page.xRobotsTags()).noindex();
    }

    private static Map<String, ?> directives(PageInspection page) {
        return Map.of(
                "statusCode",
                page.statusCode(),
                "metaRobots",
                page.metaRobots(),
                "xRobotsTags",
                page.xRobotsTags());
    }

    public record Hop(URI source, URI target, Integer statusCode) {}

    public record GraphPath(List<Hop> hops, boolean complete, boolean loop) {}

    private static GraphPath trace(
            URI start,
            Map<URI, PageInspection> pages,
            boolean canonical,
            com.crawlsight.crawler.CrawlScope.Rules urls) {
        var hops = new ArrayList<Hop>();
        Set<URI> seen = new HashSet<>();
        URI cursor = start;
        for (int i = 0; i <= MAX_HOPS; i++) {
            Cancellation.check();
            if (!seen.add(cursor)) return new GraphPath(List.copyOf(hops), true, true);
            var observed = pages.get(cursor);
            if (observed == null) break;
            URI target;
            if (canonical) {
                if (!success(observed) || !observed.html()) break;
                var targets = observed.canonicalDestinations();
                if (targets.size() > 1) break;
                target = targets.isEmpty() ? cursor : URI.create(targets.getFirst());
                if (CrawlUrls.canonicalIdentity(cursor).equals(target))
                    return new GraphPath(List.copyOf(hops), true, false);
            } else {
                if (!CrawlUrls.isRedirect(observed.statusCode()))
                    return new GraphPath(List.copyOf(hops), true, false);
                target =
                        observed.redirectLocation() == null
                                ? null
                                : observed.redirectLocation().resolvedUrl();
                if (target == null || !CrawlUrls.isHttpUrlWithoutCredentials(target)) break;
                target = urls.observedTarget(target);
            }
            if (i == MAX_HOPS) break;
            hops.add(new Hop(cursor, target, observed.statusCode()));
            cursor = target;
        }
        return new GraphPath(List.copyOf(hops), false, false);
    }

    private static Finding finding(Rule rule, URI source, Map<String, ?> evidence) {
        return relation(rule, source, null, "", evidence);
    }

    private static Finding relation(
            Rule rule, URI source, URI target, String qualifier, Map<String, ?> evidence) {
        return new Finding(rule, source, target, qualifier, evidence);
    }

    record Finding(Rule rule, URI source, URI target, String qualifier, Map<String, ?> evidence)
            implements SeoFinding {
        @Override
        public Key key() {
            return new Key(rule.name(), source, target == null ? "" : target.toString(), qualifier);
        }

        @Override
        public String message() {
            return rule.recommendation;
        }

        @Override
        public Classification classification() {
            return new Classification(rule.severity, rule.descriptor().category());
        }
    }
}
