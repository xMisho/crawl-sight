package com.crawlsight.analysis;

import static com.crawlsight.analysis.IssuePriority.Level.*;
import static com.crawlsight.analysis.IssuePriority.Population.*;

import com.crawlsight.model.SeoFinding.Severity;

public final class IssuePriority {
    private IssuePriority() {}

    public enum Level {
        P1,
        P2,
        P3,
        P4
    }

    enum Population {
        HTML("successful HTML pages"),
        TITLE("pages with a title"),
        DESCRIPTION("pages with a description"),
        LINKS("pages with internal links"),
        ALTERNATES("pages with valid hreflang"),
        DECLARATIONS("pages with hreflang declarations"),
        CANONICAL("pages with a canonical destination"),
        METRICS("pages with content metrics"),
        FINGERPRINT("pages with a content fingerprint"),
        REDIRECTS("observed redirects"),
        LISTED("fetched sitemap URLs"),
        SUCCESS_LISTED("successful sitemap URLs"),
        DEPTH("inspected non-seed pages with known depth"),
        UNKNOWN("applicability unavailable");

        final String label;

        Population(String label) {
            this.label = label;
        }
    }

    public enum Rule {
        CONFLICTING_INDEXABILITY(P1, HTML),
        CANONICAL_TARGET_NOINDEX(P1, CANONICAL),
        CANONICAL_LOOP(P1, CANONICAL),
        REDIRECT_LOOP(P1, REDIRECTS),
        CANONICAL_TARGET_ERROR(P2, CANONICAL),
        CANONICAL_TARGET_ROBOTS_BLOCKED(P2, CANONICAL),
        CONFLICTING_CANONICALS(P2, CANONICAL),
        MISSING_CANONICAL(P3, HTML),
        CANONICAL_TARGET_REDIRECT(P2, CANONICAL),
        CANONICAL_CHAIN(P2, CANONICAL),
        NOINDEX(P3, HTML),
        HREFLANG_TARGET_NOINDEX(P2, ALTERNATES),
        HREFLANG_CANONICAL_CONFLICT(P2, ALTERNATES),
        HREFLANG_TARGET_ERROR(P2, ALTERNATES),
        CONFLICTING_HREFLANG(P2, ALTERNATES),
        HREFLANG_RECIPROCITY(P2, ALTERNATES),
        INVALID_HREFLANG(P3, DECLARATIONS),
        MISSING_HREFLANG_SELF_REFERENCE(P3, ALTERNATES),
        BROKEN_INTERNAL_LINK(P2, LINKS),
        INTERNAL_LINK_5XX(P2, LINKS),
        INTERNAL_LINK_REDIRECT(P3, LINKS),
        REDIRECT_CHAIN(P2, REDIRECTS),
        SITEMAP_INVALID_URL(P2, UNKNOWN),
        SITEMAP_DUPLICATE_URL(P3, UNKNOWN),
        SITEMAP_URL_4XX(P2, LISTED),
        SITEMAP_URL_5XX(P2, LISTED),
        SITEMAP_URL_REDIRECT(P3, LISTED),
        SITEMAP_URL_NOINDEX(P2, SUCCESS_LISTED),
        SITEMAP_URL_CANONICAL_ELSEWHERE(P2, SUCCESS_LISTED),
        POTENTIAL_ORPHAN_PAGE(P2, UNKNOWN),
        EXCESSIVE_CRAWL_DEPTH(P3, DEPTH),
        FEW_INCOMING_INTERNAL_LINKS(P4, DEPTH),
        EMPTY_INTERNAL_LINK_ANCHOR(P3, UNKNOWN),
        INTERNAL_LINKING_OPPORTUNITY(P4, UNKNOWN),
        MISSING_PAGE_TITLE(P2, HTML),
        DUPLICATE_PAGE_TITLE(P3, TITLE),
        MULTIPLE_TITLES(P3, METRICS),
        SHORT_TITLE(P4, TITLE),
        LONG_TITLE(P4, TITLE),
        SHORT_META_DESCRIPTION(P4, DESCRIPTION),
        LONG_META_DESCRIPTION(P4, DESCRIPTION),
        MULTIPLE_META_DESCRIPTIONS(P3, METRICS),
        DUPLICATE_META_DESCRIPTION(P3, DESCRIPTION),
        MISSING_META_DESCRIPTION(P3, HTML),
        MISSING_H1(P3, HTML),
        MULTIPLE_H1(P4, HTML),
        IMAGE_MISSING_ALT(P3, UNKNOWN),
        MISSING_HTML_LANGUAGE(P3, METRICS),
        INVALID_HTML_LANGUAGE(P3, METRICS),
        EXACT_DUPLICATE_CONTENT(P3, FINGERPRINT),
        POTENTIALLY_THIN_CONTENT(P4, METRICS),
        POTENTIAL_SOFT_404(P3, METRICS);

        public final Level baseline;
        final Population population;

        String impact() {
            return switch (this) {
                case CONFLICTING_INDEXABILITY ->
                        "Opposing directives leave the intended indexing policy unclear.";
                case CANONICAL_TARGET_NOINDEX ->
                        "The preferred destination explicitly disallows indexing.";
                case CANONICAL_LOOP ->
                        "Circular canonical declarations have no final preferred page.";
                case REDIRECT_LOOP ->
                        "A redirect cycle prevents crawlers from reaching a final response.";
                case CANONICAL_TARGET_ERROR, CANONICAL_TARGET_ROBOTS_BLOCKED ->
                        "Crawlers may be unable to inspect the preferred destination.";
                case CONFLICTING_CANONICALS, CANONICAL_TARGET_REDIRECT, CANONICAL_CHAIN ->
                        "The declared preference does not identify one final destination directly.";
                case MISSING_CANONICAL ->
                        "Without a declared preference, search engines may choose a different"
                                + " version of a duplicate page.";
                case NOINDEX ->
                        "This directive can exclude a page from search, but exclusion may be"
                                + " intentional.";
                case HREFLANG_TARGET_NOINDEX, HREFLANG_TARGET_ERROR, HREFLANG_CANONICAL_CONFLICT ->
                        "The indicated alternate may be unavailable for its intended audience.";
                case CONFLICTING_HREFLANG,
                        HREFLANG_RECIPROCITY,
                        INVALID_HREFLANG,
                        MISSING_HREFLANG_SELF_REFERENCE ->
                        "Search engines may not recognize the relationship between language"
                                + " versions.";
                case BROKEN_INTERNAL_LINK, INTERNAL_LINK_5XX ->
                        "Following the link led to an HTTP error.";
                case INTERNAL_LINK_REDIRECT, REDIRECT_CHAIN ->
                        "Extra hops add requests before a crawler reaches the destination.";
                case SITEMAP_INVALID_URL, SITEMAP_URL_4XX, SITEMAP_URL_5XX ->
                        "A submitted location cannot be used as a working discovery path.";
                case SITEMAP_DUPLICATE_URL -> "Repeated declarations add no new discovery paths.";
                case SITEMAP_URL_REDIRECT, SITEMAP_URL_CANONICAL_ELSEWHERE, SITEMAP_URL_NOINDEX ->
                        "The sitemap nominates a URL whose response points away from indexing it.";
                case POTENTIAL_ORPHAN_PAGE ->
                        "Discovery may depend on the sitemap because no incoming link was"
                                + " observed.";
                case EXCESSIVE_CRAWL_DEPTH,
                        FEW_INCOMING_INTERNAL_LINKS,
                        INTERNAL_LINKING_OPPORTUNITY ->
                        "Internal paths can affect discovery, but their importance depends on the"
                                + " site structure.";
                case EMPTY_INTERNAL_LINK_ANCHOR ->
                        "The observed link lacks context about its destination.";
                case MISSING_PAGE_TITLE ->
                        "The page lacks a primary signal for its topic and search result title.";
                case DUPLICATE_PAGE_TITLE, MULTIPLE_TITLES ->
                        "The title may not clearly distinguish this page.";
                case SHORT_TITLE, LONG_TITLE, SHORT_META_DESCRIPTION, LONG_META_DESCRIPTION ->
                        "Length alone does not show whether the text serves its purpose.";
                case MULTIPLE_META_DESCRIPTIONS,
                        DUPLICATE_META_DESCRIPTION,
                        MISSING_META_DESCRIPTION ->
                        "The page may lack a distinct summary for search snippets.";
                case MISSING_H1, MULTIPLE_H1 ->
                        "Heading structure can affect how readers identify the main topic.";
                case IMAGE_MISSING_ALT ->
                        "Missing alternative text may hide meaningful image content.";
                case MISSING_HTML_LANGUAGE, INVALID_HTML_LANGUAGE ->
                        "Assistive technology may use the wrong language.";
                case EXACT_DUPLICATE_CONTENT ->
                        "Matching text may make separate pages hard to distinguish.";
                case POTENTIALLY_THIN_CONTENT ->
                        "A low word count alone does not establish poor content quality.";
                case POTENTIAL_SOFT_404 ->
                        "A successful response may still describe a missing page.";
            };
        }

        boolean groupedUrls() {
            return this == DUPLICATE_PAGE_TITLE
                    || this == DUPLICATE_META_DESCRIPTION
                    || this == EXACT_DUPLICATE_CONTENT;
        }

        Rule(Level baseline, Population population) {
            this.baseline = baseline;
            this.population = population;
        }
    }

    public record Decision(Level priority, String rationale) {}

    public static Decision decide(
            Rule rule,
            Severity severity,
            int affected,
            Integer eligible,
            boolean incomplete,
            boolean unverifiedOnly) {
        String base = rule.baseline + " baseline. ";
        if (unverifiedOnly)
            return new Decision(P4, base + "No confirmed finding. Verification is still needed.");
        if (severity == null || affected == 0) {
            return new Decision(
                    P4, base + "Missing severity or affected URL evidence limits confidence.");
        }
        String context = base + rule.impact() + " ";
        if (rule.baseline == P1 || rule.baseline == P4)
            return new Decision(rule.baseline, context.strip());
        if (incomplete)
            return new Decision(
                    rule.baseline, context + "Incomplete evidence prevents escalation by reach.");
        boolean broad = eligible != null && affected >= 5 && affected * 5L >= eligible;
        if (broad
                && severity == Severity.HIGH
                && (rule == Rule.SITEMAP_URL_5XX || rule == Rule.SITEMAP_URL_NOINDEX)) {
            return new Decision(
                    P1,
                    context
                            + "High-severity access or indexing failures affect at least five"
                            + " listed URLs and 20% of those checked.");
        }
        if (broad && rule.baseline == P3 && severity.compareTo(Severity.MEDIUM) >= 0) {
            return new Decision(
                    P2,
                    context
                            + "At least medium severity across five or more URLs and at least 20%"
                            + " of eligible pages.");
        }
        return new Decision(rule.baseline, context.strip());
    }
}
