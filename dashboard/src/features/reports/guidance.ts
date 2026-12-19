const ruleLabels: Record<string, string> = {
  NOINDEX: "Noindex directive",
  CONFLICTING_INDEXABILITY: "Conflicting indexability directives",
  MISSING_HREFLANG_SELF_REFERENCE: "Missing hreflang self-reference",
  CONFLICTING_HREFLANG: "Conflicting hreflang declarations",
  CANONICAL_TARGET_ERROR: "Canonical target returns an HTTP error",
  CANONICAL_TARGET_REDIRECT: "Canonical target redirects",
  HREFLANG_TARGET_ERROR: "Hreflang target returns an HTTP error",
  INTERNAL_LINK_REDIRECT: "Internal link points to a redirect",
  MISSING_META_DESCRIPTION: "Missing meta description",
  DUPLICATE_META_DESCRIPTION: "Duplicate meta descriptions",
  MISSING_H1: "Missing H1 heading",
  MULTIPLE_H1: "Multiple H1 headings",
  MISSING_CANONICAL: "Missing canonical tag",
  CONFLICTING_CANONICALS: "Conflicting canonical URLs",
  DUPLICATE_PAGE_TITLE: "Duplicate page titles",
  BROKEN_INTERNAL_LINK: "Broken internal link",
  HREFLANG_RECIPROCITY: "Hreflang reciprocity",
  INVALID_HREFLANG: "Invalid hreflang",
  MISSING_PAGE_TITLE: "Missing page title",
  POTENTIAL_ORPHAN_PAGE: "Potential orphan page",
  EXCESSIVE_CRAWL_DEPTH: "Excessive crawl depth",
  FEW_INCOMING_INTERNAL_LINKS: "Few incoming internal links",
  EMPTY_INTERNAL_LINK_ANCHOR: "Empty internal link anchor",
  INTERNAL_LINKING_OPPORTUNITY: "Internal linking opportunity",
};

const recommendations: Record<string, string> = {
  NOINDEX: "Review whether the page should appear in search. Remove noindex from the applicable meta tags and response headers if it should be indexed.",
  CONFLICTING_INDEXABILITY: "Make the robots meta tag and HTTP header agree for each affected crawler.",
  MISSING_HREFLANG_SELF_REFERENCE: "Add a valid hreflang declaration for this page’s own language and URL.",
  CONFLICTING_HREFLANG: "Choose one destination per hreflang language or region code on the page.",
  CANONICAL_TARGET_ERROR: "Restore the canonical target or update the declaration to the preferred working URL.",
  CANONICAL_TARGET_REDIRECT: "Point the canonical link at the preferred final URL that returns a successful response.",
  HREFLANG_TARGET_ERROR: "Restore the alternate page or update the hreflang declaration to a working localized URL.",
  INTERNAL_LINK_REDIRECT: "Update the link to point directly to the working final URL.",
  MISSING_META_DESCRIPTION: "Add a nonblank meta description in the HTML head that summarizes the page.",
  DUPLICATE_META_DESCRIPTION: "Write a distinct meta description for each page.",
  MISSING_H1: "Add an H1 that describes the main topic of the page.",
  MULTIPLE_H1: "Review the heading structure. Where one main heading makes sense, use H2 or lower for subsections.",
  MISSING_CANONICAL: "Add a canonical link in the HTML head pointing to the preferred URL.",
  BROKEN_INTERNAL_LINK: "Update the source link to a working URL, restore the target page, or remove the link if it is obsolete.",
  CONFLICTING_CANONICALS: "Choose the preferred URL and keep a single canonical declaration pointing to it.",
  DUPLICATE_PAGE_TITLE: "Give each distinct page a title that describes its own content.",
  HREFLANG_RECIPROCITY: "Ensure the alternate page can be crawled and declares a return hreflang link to the source.",
  INVALID_HREFLANG: "Correct the language and region codes and make sure the declaration points to a valid HTTP(S) URL.",
  MISSING_PAGE_TITLE: "Add a descriptive, nonblank title element inside the page’s HTML head.",
  POTENTIAL_ORPHAN_PAGE: "Add a contextual internal link from a relevant, reachable page.",
  EXCESSIVE_CRAWL_DEPTH: "Link from a relevant page closer to a crawl seed.",
  FEW_INCOMING_INTERNAL_LINKS: "Add contextual links from other relevant pages where useful.",
  EMPTY_INTERNAL_LINK_ANCHOR: "Give the link descriptive text or an accessible name.",
  INTERNAL_LINKING_OPPORTUNITY: "Consider linking directly to the target if it is relevant to the source page.",
};

export function ruleLabel(rule: string) {
  return ruleLabels[rule] ?? rule.replaceAll('_', ' ').toLowerCase();
}

export function recommendation(rule: string, unverified: boolean) {
  if (unverified) return 'Check why the target was outside the observed coverage, then run an audit that can inspect it.';
  return recommendations[rule] ?? 'Review the recorded evidence for this check and recrawl after making a change.';
}

const descriptions: Record<string, string> = {
  NOINDEX: 'Detects noindex in the HTML robots metadata or HTTP X-Robots-Tag header.',
  CONFLICTING_INDEXABILITY: 'Flags contradictory index and noindex directives for the same crawler.',
  MISSING_HREFLANG_SELF_REFERENCE: 'Checks whether a page with hreflang alternates includes its own URL.',
  CONFLICTING_HREFLANG: 'Finds hreflang codes that point to more than one destination from the same page.',
  CANONICAL_TARGET_ERROR: 'Checks whether an observed canonical destination returned an HTTP error.',
  CANONICAL_TARGET_REDIRECT: 'Checks whether an observed canonical destination returned a redirect.',
  HREFLANG_TARGET_ERROR: 'Checks whether an observed hreflang destination returned an HTTP error.',
  INTERNAL_LINK_REDIRECT: 'Identifies internal links whose observed destination returned a redirect.',
  MISSING_META_DESCRIPTION: 'Finds successfully inspected HTML pages with a missing or blank meta description.',
  DUPLICATE_META_DESCRIPTION: 'Groups pages that share a nonblank meta description.',
  MISSING_H1: 'Finds HTML pages without an H1 heading.',
  MULTIPLE_H1: 'Identifies HTML pages with more than one H1 heading.',
  MISSING_CANONICAL: 'Finds HTML pages missing a canonical declaration.',
  BROKEN_INTERNAL_LINK: 'Identifies internal links with an observed HTTP error at the destination.',
  CONFLICTING_CANONICALS: 'Finds pages declaring multiple distinct canonical destinations.',
  DUPLICATE_PAGE_TITLE: 'Groups pages that share a nonblank title.',
  HREFLANG_RECIPROCITY: 'Checks return links between hreflang alternates and records when coverage prevents verification.',
  INVALID_HREFLANG: 'Identifies malformed hreflang declarations.',
  MISSING_PAGE_TITLE: 'Finds successfully inspected HTML pages with a missing or blank title.',
  POTENTIAL_ORPHAN_PAGE: "Finds inspected sitemap pages with no incoming links observed in the crawl.",
  EXCESSIVE_CRAWL_DEPTH: "Finds pages whose shortest observed link path exceeds the configured depth threshold.",
  FEW_INCOMING_INTERNAL_LINKS: "Finds reachable pages with only one observed linking page.",
  EMPTY_INTERNAL_LINK_ANCHOR: "Finds links with no observed anchor text or accessible label.",
  INTERNAL_LINKING_OPPORTUNITY: "Identifies observed two-hop paths that could provide a shorter route to a deep page.",
};

export function ruleDescription(rule: string) {
  return descriptions[rule] ?? 'This check is registered in the server’s SEO audit engine.';
}

export const categoryLabel = (value: string) => ({ ON_PAGE: 'On-page SEO', INTERNAL_LINKS: 'Internal links',
  INTERNATIONAL_SEO: 'International SEO' }[value] ?? value.replaceAll('_', ' '));
