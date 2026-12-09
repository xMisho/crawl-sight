package com.crawlsight.analysis;

import com.crawlsight.crawler.SiteCrawler.CrawlEntry;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.model.PageInspection;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SeoAuditEngineTest {
    @Test
    void ordersFindingsIndependentlyOfRuleAndCrawlOrder() {
        URI a = URI.create("https://example.test/a");
        URI z = URI.create("https://example.test/z");
        URI missing = URI.create("https://example.test/missing");
        var aPage = untitledPage(a, missing);
        var zPage = untitledPage(z, missing);
        var brokenPage = new CrawlEntry(missing, new PageInspection(404, "", "", List.of(), "", List.of(),
                false, List.of()), null);
        var expected = List.of(new BrokenLinks.Finding(a, missing, 404), new BrokenLinks.Finding(z, missing, 404),
                new MissingPageTitle.Finding(a), new MissingPageTitle.Finding(z));

        assertEquals(expected, new SeoAuditEngine(List.of(new MissingPageTitle(), new BrokenLinks()))
                .audit(new CrawlResult(List.of(zPage, brokenPage, aPage), 0, List.of(), null)));
        assertEquals(expected, new SeoAuditEngine(List.of(new BrokenLinks(), new MissingPageTitle()))
                .audit(new CrawlResult(List.of(brokenPage, aPage, zPage), 0, List.of(), null)));
    }

    @Test
    void usesEvidenceToOrderFindingsWithTheSameStableKey() {
        URI source = URI.create("https://example.test/en");
        URI target = URI.create("https://example.test/tr");
        var lowercase = new HreflangReciprocity.Finding(HreflangReciprocity.Outcome.UNVERIFIED, source, target, "tr");
        var uppercase = new HreflangReciprocity.Finding(HreflangReciprocity.Outcome.UNVERIFIED, source, target, "TR");
        assertEquals(lowercase.key(), uppercase.key());

        var crawl = new CrawlResult(List.of(), 0, List.of(), null);
        assertEquals(List.of(uppercase, lowercase),
                new SeoAuditEngine(List.of(pages -> List.of(lowercase, uppercase))).audit(crawl));
        assertEquals(List.of(uppercase, lowercase),
                new SeoAuditEngine(List.of(pages -> List.of(uppercase, lowercase))).audit(crawl));
    }

    private static CrawlEntry untitledPage(URI url, URI link) {
        return new CrawlEntry(url, new PageInspection(200, "", "", List.of(), "", List.of(link.toString()),
                true, List.of()), null);
    }
}
