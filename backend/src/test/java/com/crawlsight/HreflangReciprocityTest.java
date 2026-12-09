package com.crawlsight;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HreflangReciprocityTest {
    private static final URI ENGLISH = URI.create("http://localhost/en");
    private static final URI TURKISH = URI.create("http://localhost/tr");

    @Test
    void flagsMissingReturnLinkAndClearsItAfterFix() {
        var english = page(ENGLISH, 200, true, new PageInspection.Hreflang("tr", TURKISH));
        var broken = page(TURKISH, 200, true);
        var fixed = page(TURKISH, 200, true,
                new PageInspection.Hreflang("en", URI.create("http://LOCALHOST:80/en#top")));

        assertEquals(List.of(new HreflangReciprocity.Finding(
                HreflangReciprocity.Outcome.MISSING_RETURN_LINK, ENGLISH, TURKISH, "tr")),
                new HreflangReciprocity().analyze(new SiteCrawler.CrawlResult(List.of(english, broken), 0, List.of(), null)));
        assertEquals(List.of(),
                new HreflangReciprocity().analyze(new SiteCrawler.CrawlResult(List.of(english, fixed), 0, List.of(), null)));
    }

    @Test
    void distinguishesUnverifiedTargetsFromMissingReturnLinks() {
        var english = page(ENGLISH, 200, true, new PageInspection.Hreflang("tr", TURKISH));
        var expected = List.of(new HreflangReciprocity.Finding(
                HreflangReciprocity.Outcome.UNVERIFIED, ENGLISH, TURKISH, "tr"));
        var rule = new HreflangReciprocity();

        assertEquals(expected, rule.analyze(new SiteCrawler.CrawlResult(List.of(english), 1, List.of(), null)));
        for (var unavailable : List.of(page(TURKISH, 200, false), page(TURKISH, 404, true),
                new SiteCrawler.CrawlEntry(TURKISH, null, "Connection failed"))) {
            assertEquals(expected, rule.analyze(new SiteCrawler.CrawlResult(List.of(english, unavailable), 0, List.of(), null)));
        }
    }

    private static SiteCrawler.CrawlEntry page(URI url, int status, boolean html,
                                              PageInspection.Hreflang... alternates) {
        var inspection = new PageInspection(status, "", "", List.of(), "", List.of(), html, List.of(alternates));
        return new SiteCrawler.CrawlEntry(url, inspection, null);
    }
}
