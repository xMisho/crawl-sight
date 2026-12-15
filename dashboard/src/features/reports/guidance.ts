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
};

export function ruleLabel(rule: string) {
  return ruleLabels[rule] ?? rule.replaceAll('_', ' ').toLowerCase();
}

export function recommendation(rule: string, unverified: boolean) {
  if (unverified) return 'Check why the target was outside the observed coverage, then run an audit that can inspect it.';
  return recommendations[rule] ?? 'Review the recorded evidence for this check and recrawl after making a change.';
}
