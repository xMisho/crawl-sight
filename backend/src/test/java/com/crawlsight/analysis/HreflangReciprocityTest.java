package com.crawlsight.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.crawlsight.crawler.SiteCrawler;
import com.crawlsight.model.PageInspection;
import com.crawlsight.model.SeoFinding;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

class HreflangReciprocityTest {
    private static final URI ENGLISH = URI.create("http://localhost/en");
    private static final URI TURKISH = URI.create("http://localhost/tr");

    @Test
    void languageCaseDoesNotDuplicateKeys() {
        var source =
                page(
                        ENGLISH,
                        200,
                        true,
                        new PageInspection.Hreflang("tr", TURKISH),
                        new PageInspection.Hreflang("TR", TURKISH));
        var findings =
                engine().audit(
                                new SiteCrawler.CrawlResult(
                                        List.of(source, page(TURKISH, 200, true)),
                                        0,
                                        List.of(),
                                        null));
        assertEquals(findings.stream().map(SeoFinding::key).distinct().count(), findings.size());
        assertEquals(1, findings.size());
    }

    @Test
    void flagsMissingReturnLinkAndClearsItAfterFix() {
        var english = page(ENGLISH, 200, true, new PageInspection.Hreflang("tr", TURKISH));
        var broken = page(TURKISH, 200, true);
        var fixed =
                page(
                        TURKISH,
                        200,
                        true,
                        new PageInspection.Hreflang(
                                "en", URI.create("http://LOCALHOST:80/en#top")));

        assertEquals(
                List.of(
                        new HreflangReciprocity.Finding(
                                HreflangReciprocity.Outcome.MISSING_RETURN_LINK,
                                ENGLISH,
                                TURKISH,
                                "tr")),
                engine().audit(
                                new SiteCrawler.CrawlResult(
                                        List.of(english, broken), 0, List.of(), null)));
        assertEquals(
                List.of(),
                engine().audit(
                                new SiteCrawler.CrawlResult(
                                        List.of(english, fixed), 0, List.of(), null)));
    }

    @Test
    void distinguishesUnverifiedTargetsFromMissingReturnLinks() {
        var english = page(ENGLISH, 200, true, new PageInspection.Hreflang("tr", TURKISH));
        var expected =
                List.of(
                        new HreflangReciprocity.Finding(
                                HreflangReciprocity.Outcome.UNVERIFIED, ENGLISH, TURKISH, "tr"));
        var engine = engine();

        assertEquals(
                expected,
                engine.audit(new SiteCrawler.CrawlResult(List.of(english), 1, List.of(), null)));
        for (var unavailable :
                List.of(
                        page(TURKISH, 200, false),
                        page(TURKISH, 404, true),
                        new SiteCrawler.CrawlEntry(TURKISH, null, "Connection failed"))) {
            assertEquals(
                    expected,
                    engine.audit(
                            new SiteCrawler.CrawlResult(
                                    List.of(english, unavailable), 0, List.of(), null)));
        }
    }

    @Test
    void findingKeysStayStableWhenEvidenceChanges() {
        var missing =
                new HreflangReciprocity.Finding(
                        HreflangReciprocity.Outcome.MISSING_RETURN_LINK, ENGLISH, TURKISH, "TR");
        var unverified =
                new HreflangReciprocity.Finding(
                        HreflangReciprocity.Outcome.UNVERIFIED, ENGLISH, TURKISH, "tr");

        assertEquals(missing.key(), unverified.key());
        assertEquals(
                new BrokenLinks.Finding(ENGLISH, TURKISH, 404).key(),
                new BrokenLinks.Finding(ENGLISH, TURKISH, 410).key());
    }

    @Test
    void exposesMalformedDeclarationsWithTheirSourceAsSeparateFindings() {
        var invalid =
                new PageInspection.InvalidHreflang(
                        "en_US", "/en", "Missing or malformed language tag");
        var html =
                new PageInspection(
                        200,
                        "",
                        "",
                        List.of(),
                        "",
                        List.of(),
                        true,
                        List.of(),
                        List.of(),
                        List.of(invalid),
                        List.of(),
                        List.of(),
                        null);
        var crawl =
                new SiteCrawler.CrawlResult(
                        List.of(new SiteCrawler.CrawlEntry(ENGLISH, html, null)),
                        0,
                        List.of(),
                        null);
        var engine = engine();

        assertEquals(
                List.of(new HreflangReciprocity.InvalidDeclaration(ENGLISH, invalid)),
                engine.audit(crawl));
    }

    @Test
    void classifiesUnverifiedTargetsAsInformational() {
        var finding =
                new HreflangReciprocity.Finding(
                        HreflangReciprocity.Outcome.UNVERIFIED, ENGLISH, TURKISH, "tr");
        assertEquals(SeoFinding.Severity.INFO, finding.classification().severity());
        assertEquals(SeoFinding.Category.INTERNATIONAL_SEO, finding.classification().category());
    }

    private static SeoAuditEngine engine() {
        return new SeoAuditEngine(List.of(new HreflangReciprocity()));
    }

    private static SiteCrawler.CrawlEntry page(
            URI url, int status, boolean html, PageInspection.Hreflang... alternates) {
        var inspection =
                new PageInspection(
                        status, "", "", List.of(), "", List.of(), html, List.of(alternates));
        return new SiteCrawler.CrawlEntry(url, inspection, null);
    }
}
