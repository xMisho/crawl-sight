package com.crawlsight.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.crawlsight.crawler.SiteCrawler.CrawlEntry;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.inspection.HtmlPageParser;
import com.crawlsight.model.SeoFinding;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

class NoindexRelationshipTest {
    private static final String NOINDEX = "<meta name=robots content=noindex>";
    private static final String FR = "<link rel=alternate hreflang=fr href='/fr'>";
    private static final String EN = "<link rel=alternate hreflang=en href='/en'>";
    private static final String CANONICAL = "CANONICAL_TARGET_NOINDEX";
    private static final String ALTERNATE = "HREFLANG_TARGET_NOINDEX";
    private static final SeoAuditEngine ENGINE =
            new SeoAuditEngine(List.of(new Indexability()), new AdvancedAudit());

    private static CrawlEntry page(String path, String head) throws Exception {
        URI url = URI.create("https://example.test" + path);
        var body =
                ("<html><head>" + head + "</head><body>Page</body></html>")
                        .getBytes(StandardCharsets.UTF_8);
        return new CrawlEntry(url, new HtmlPageParser().parse(url, 200, "text/html", body), null);
    }

    private static String canonical(String target) {
        return "<link rel=canonical href='" + target + "'>";
    }

    private static List<String> sources(String rule, CrawlEntry... pages) {
        return ENGINE.audit(new CrawlResult(List.of(pages), 0, List.of(), null)).stream()
                .filter(f -> f.key().rule().equals(rule))
                .map(f -> f.key().source().getRawPath())
                .sorted()
                .toList();
    }

    @Test
    void excludedSelfCanonicalKeepsOnlyInformationalNoindex() throws Exception {
        var self = page("/private", NOINDEX + canonical("/private"));
        var findings =
                ENGINE.audit(new CrawlResult(List.of(self), 0, List.of(), null)).stream()
                        .filter(f -> f.key().rule().endsWith("NOINDEX"))
                        .toList();
        assertEquals(List.of("NOINDEX"), findings.stream().map(f -> f.key().rule()).toList());
        assertEquals(SeoFinding.Severity.INFO, findings.getFirst().classification().severity());
        assertEquals(IssuePriority.Level.P3, IssuePriority.Rule.NOINDEX.baseline);
    }

    @Test
    void equivalentSelfCanonical() throws Exception {
        assertEquals(
                List.of(),
                sources(
                        CANONICAL,
                        page("/café", NOINDEX + canonical("https://EXAMPLE.TEST:443/caf%C3%A9"))));
    }

    @Test
    void indexableSourceExcludedTarget() throws Exception {
        assertEquals(
                List.of("/en"),
                sources(CANONICAL, page("/en", canonical("/fr")), page("/fr", NOINDEX)));
        assertEquals(IssuePriority.Level.P1, IssuePriority.Rule.CANONICAL_TARGET_NOINDEX.baseline);
    }

    @Test
    void excludedSourceExcludedTarget() throws Exception {
        assertEquals(
                List.of("/en"),
                sources(CANONICAL, page("/en", NOINDEX + canonical("/fr")), page("/fr", NOINDEX)));
    }

    @Test
    void excludedSourceIndexableTarget() throws Exception {
        assertEquals(
                List.of(),
                sources(CANONICAL, page("/en", NOINDEX + canonical("/fr")), page("/fr", "")));
    }

    @Test
    void queryDifferenceRemainsDistinct() throws Exception {
        assertEquals(
                List.of("/item"),
                sources(
                        CANONICAL,
                        page("/item?id=1", canonical("?id=2")),
                        page("/item?id=2", NOINDEX)));
    }

    @Test
    void isolatedAlternateKeepsPageDirective() throws Exception {
        var self = page("/fr", NOINDEX + FR);
        assertEquals(List.of("/fr"), sources("NOINDEX", self));
        assertEquals(List.of(), sources(ALTERNATE, self));
    }

    @Test
    void crossPageAlternate() throws Exception {
        assertEquals(List.of("/en"), sources(ALTERNATE, page("/en", FR), page("/fr", NOINDEX)));
        assertEquals(IssuePriority.Level.P2, IssuePriority.Rule.HREFLANG_TARGET_NOINDEX.baseline);
    }

    @Test
    void reciprocalClusterRetainsBothRelationships() throws Exception {
        assertEquals(
                List.of("/en", "/fr"),
                sources(ALTERNATE, page("/fr", NOINDEX + FR + EN), page("/en", EN + FR)));
    }

    @Test
    void incomingOnlyClusterIsOrderIndependent() throws Exception {
        var fr = page("/fr", NOINDEX + FR);
        var en = page("/en", FR);
        assertEquals(List.of("/en", "/fr"), sources(ALTERNATE, fr, en));
        assertEquals(sources(ALTERNATE, fr, en), sources(ALTERNATE, en, fr));
    }

    @Test
    void indexableCluster() throws Exception {
        assertEquals(List.of(), sources(ALTERNATE, page("/fr", FR + EN), page("/en", FR + EN)));
    }

    @Test
    void missingTargetsDoNotProveNoindex() throws Exception {
        var en = page("/en", canonical("/fr") + FR);
        assertEquals(List.of(), sources(CANONICAL, en));
        assertEquals(List.of(), sources(ALTERNATE, en));
    }
}
