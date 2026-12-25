package com.crawlsight.analysis;

import static org.junit.jupiter.api.Assertions.*;

import com.crawlsight.compare.CrawlComparison;
import com.crawlsight.crawler.CrawlScope;
import com.crawlsight.crawler.SiteCrawler.CrawlEntry;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.export.AuditJson;
import com.crawlsight.inspection.HtmlPageParser;
import com.crawlsight.model.MetadataThresholds;
import com.crawlsight.model.PageInspection;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

class AdvancedAuditTest {
    private static final URI ORIGIN = URI.create("https://example.test/");
    private static final SeoAuditEngine ENGINE = new SeoAuditEngine(List.of(), new AdvancedAudit());

    @Test
    void siblingArticlesContributeOnce() throws Exception {
        String body = "<article>Same lead</article><article>Different content ";
        var a = html("a", "en", "", body + "A</article>");
        var b = html("b", "en", "", body + "B</article>");
        var c = html("c", "en", "", "<main>" + body + "A</article></main>");
        assertEquals(5, a.page().contentMetrics().wordCount());
        assertEquals(
                a.page().contentMetrics().fingerprint(), c.page().contentMetrics().fingerprint());
        assertNotEquals(
                a.page().contentMetrics().fingerprint(), b.page().contentMetrics().fingerprint());
        assertEquals(
                1,
                ENGINE.audit(new CrawlResult(List.of(a, b, c), 0, List.of(), null)).stream()
                        .filter(f -> f.key().rule().equals("EXACT_DUPLICATE_CONTENT"))
                        .count());
    }

    @Test
    void unicodeErrorsAndDistinctSlashCanonicalsAreReported() throws Exception {
        var source =
                html(
                        "source",
                        "en",
                        "<link rel=canonical href='/caf%C3%A9'><link rel=alternate hreflang=fr"
                                + " href='/caf%C3%A9'>",
                        "<a href='/caf%C3%A9'>Missing</a>");
        var slash =
                html(
                        "slash",
                        "en",
                        "<link rel=canonical href='/x//y'><link rel=canonical href='/x/y'>",
                        "Text");
        var engine =
                new SeoAuditEngine(
                        List.of(
                                new DestinationHealth(),
                                new BrokenLinks(),
                                new ConflictingCanonicals()));
        var findings =
                engine.audit(
                        new CrawlResult(
                                List.of(source, slash, response("café", 404)), 0, List.of(), null));
        assertEquals(
                java.util.Set.of(
                        "CANONICAL_TARGET_ERROR",
                        "HREFLANG_TARGET_ERROR",
                        "BROKEN_INTERNAL_LINK",
                        "CONFLICTING_CANONICALS"),
                findings.stream().map(f -> f.key().rule()).collect(Collectors.toSet()));
        assertEquals(findings.size(), findings.stream().map(f -> f.key()).distinct().count());
    }

    @Test
    void differentQueriesAndSlashesRemainDistinctUntilVerified() throws Exception {
        for (String other : List.of("/dir/item/?id=1", "/dir/item?id=2", "/dir/item", "/old")) {
            var source =
                    html(
                            "source",
                            "en",
                            "<link rel=alternate hreflang=fr href='/dir/item?id=1'>",
                            "Source");
            var target =
                    html(
                            "dir/item?id=1",
                            "fr",
                            "<link rel=canonical href='" + other + "'>",
                            "Target");
            var old = redirect("old", "dir/item?id=1");
            var before =
                    report(
                            new CrawlResult(List.of(source, target, old), 0, List.of(), null),
                            CrawlScope.DEFAULT);
            var fixed = html("dir/item?id=1", "fr", "<link rel=canonical href='?id=1'>", "Target");
            var after =
                    report(
                            new CrawlResult(List.of(source, fixed, old), 0, List.of(), null),
                            CrawlScope.DEFAULT);
            var partial =
                    report(
                            new CrawlResult(List.of(source), 0, List.of(), null),
                            CrawlScope.DEFAULT);
            var compare = CrawlComparison.standard();
            String rule = "HREFLANG_CANONICAL_CONFLICT";
            assertEquals(
                    CrawlComparison.Status.STILL_PRESENT,
                    status(compare.compare(before, before), rule));
            assertEquals(
                    CrawlComparison.Status.RESOLVED, status(compare.compare(before, after), rule));
            assertEquals(
                    CrawlComparison.Status.UNVERIFIED,
                    status(compare.compare(before, partial), rule));
        }
    }

    @Test
    void selfCanonicalAlternatesDoNotConflict() throws Exception {
        for (var pair :
                List.of(
                        List.of("dir/page", "HTTPS://EXAMPLE.TEST:443/dir/./page#top"),
                        List.of("dir/page", "../dir/page"),
                        List.of("dir/", "./"),
                        List.of("dir/page?id=1", "?id=1"),
                        List.of("café", "/caf%C3%A9"))) {
            var path = pair.getFirst();
            var source =
                    html(
                            "source",
                            "en",
                            "<link rel=alternate hreflang=fr href='/" + path + "'>",
                            "Source");
            var page =
                    html(
                            path,
                            "fr",
                            "<link rel=canonical href='" + pair.getLast() + "'>",
                            "Target");
            var crawl =
                    new CrawlResult(
                            List.of(source, page, redirect("old", path)), 0, List.of(), null);
            assertEquals(
                    List.of(ORIGIN.resolve(path).toASCIIString()),
                    page.page().canonicalDestinations());
            assertFalse(
                    ENGINE.audit(crawl).stream()
                            .anyMatch(f -> f.key().rule().contains("CANONICAL")),
                    path);
            var previous = html(path, "fr", "<link rel=canonical href='/elsewhere'>", "Target");
            var before =
                    report(
                            new CrawlResult(List.of(source, previous), 0, List.of(), null),
                            CrawlScope.DEFAULT);
            var comparison =
                    CrawlComparison.standard().compare(before, report(crawl, CrawlScope.DEFAULT));
            assertEquals(
                    CrawlComparison.Status.RESOLVED,
                    status(comparison, "HREFLANG_CANONICAL_CONFLICT"),
                    path);
        }
    }

    @Test
    void equivalentEncodedDeclarationsAreOneDestination() throws Exception {
        var page =
                html(
                        "café",
                        "fr",
                        "<link rel=canonical href='/café'><link rel=canonical href='/caf%C3%A9'>",
                        "Target");
        assertEquals(
                List.of("https://example.test/caf%C3%A9"), page.page().canonicalDestinations());
    }

    @Test
    void allAdvancedRulesProduceObservedEvidenceAndGuidance() throws Exception {
        String shortHead =
                "<title>404</title><title>Second</title><meta name=description content=Tiny><meta"
                    + " name=description content=Extra><link rel=canonical href=/alternate><link"
                    + " rel=alternate hreflang=fr href=/alternate>";
        String longHead =
                "<title>"
                        + "Long title ".repeat(9)
                        + "</title><meta name=description content='"
                        + "Long description. ".repeat(11)
                        + "'>";
        var crawl =
                new CrawlResult(
                        List.of(
                                html(
                                        "short",
                                        "",
                                        shortHead,
                                        "<h1>Page not found</h1><img src='/photo'><img alt=''"
                                                + " src='/decor'><a href='/error'>Error</a>"),
                                html(
                                        "long",
                                        "en_US",
                                        longHead,
                                        "<main>Exact normalized content</main>"),
                                html(
                                        "copy",
                                        "en",
                                        "<title>Duplicate content</title>",
                                        "<main> EXACT normalized content </main>"),
                                html(
                                        "alternate",
                                        "fr",
                                        "<meta name=robots content=noindex><link rel=canonical"
                                                + " href=/final>",
                                        "Alternate"),
                                html("final", "fr", "<link rel=canonical href=/final>", "Final"),
                                html(
                                        "loop-a",
                                        "en",
                                        "<link rel=canonical href=/loop-b>",
                                        "First loop"),
                                html(
                                        "loop-b",
                                        "en",
                                        "<link rel=canonical href=/loop-a>",
                                        "Second loop"),
                                html(
                                        "blocked-source",
                                        "en",
                                        "<link rel=canonical href=/blocked>",
                                        "Blocked target"),
                                redirect("r1", "r2"),
                                redirect("r2", "final"),
                                redirect("cycle-a", "cycle-b"),
                                redirect("cycle-b", "cycle-a"),
                                redirect("unverified", "unknown"),
                                response("error", 503)),
                        0,
                        List.of(ORIGIN.resolve("blocked")),
                        null);
        var findings = ENGINE.audit(crawl);
        var rules = findings.stream().map(f -> f.key().rule()).collect(Collectors.toSet());
        assertEquals(
                java.util.Arrays.stream(AdvancedAudit.Rule.values())
                        .map(Enum::name)
                        .collect(Collectors.toSet()),
                rules);
        assertTrue(
                findings.stream()
                        .allMatch(
                                finding ->
                                        !finding.message().isBlank()
                                                && !finding.evidence().isEmpty()));
        var alt =
                findings.stream()
                        .filter(f -> f.key().rule().equals("IMAGE_MISSING_ALT"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(1, alt.evidence().get("count"));
        var report = report(crawl, CrawlScope.DEFAULT);
        var traces = report.at("/coverage/redirectChains").values();
        assertTrue(
                traces.stream()
                        .anyMatch(
                                row ->
                                        row.path("source").asString().endsWith("/unverified")
                                                && !row.path("complete").asBoolean()));
        assertTrue(
                traces.stream()
                        .anyMatch(
                                row ->
                                        row.path("source").asString().endsWith("/r1")
                                                && row.path("terminalStatus").asInt() == 200));
    }

    @Test
    void metadataResolutionRequiresComparableThresholdsAndObservedContent() throws Exception {
        var bad =
                new CrawlResult(
                        List.of(html("item", "en", "<title>Short</title>", "Product")),
                        0,
                        List.of(),
                        null);
        var good =
                new CrawlResult(
                        List.of(
                                html(
                                        "item",
                                        "en",
                                        "<title>A descriptive product title for readers</title>",
                                        "Product")),
                        0,
                        List.of(),
                        null);
        var missing = new CrawlResult(List.of(), 0, List.of(ORIGIN.resolve("item")), null);
        var scope =
                new CrawlScope(
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        false,
                        0,
                        null,
                        null,
                        new MetadataThresholds(16, 55, 60, 170));
        var before = report(bad, scope);
        var after = report(good, scope);
        var comparator = CrawlComparison.standard();
        assertEquals(
                CrawlComparison.Status.RESOLVED,
                status(comparator.compare(before, after), "SHORT_TITLE"));
        assertEquals(
                CrawlComparison.Status.UNVERIFIED,
                status(comparator.compare(before, report(missing, scope)), "SHORT_TITLE"));
        assertEquals(
                CrawlComparison.Status.UNVERIFIED,
                status(
                        comparator.compare(before, report(good, CrawlScope.DEFAULT)),
                        "SHORT_TITLE"));
        assertTrue(
                comparator.analyzeRegression(after, before).confirmedRegressionKeys().stream()
                        .anyMatch(key -> key.rule().equals("SHORT_TITLE")));
    }

    @Test
    void sitemapDeclarationFixesRequireCompleteInventoryAndBothSourceDocuments() throws Exception {
        var mapper = JsonMapper.builder().build();
        String base =
                """
                {"schemaVersion":1,"startUrl":"https://example.test/","configuration":{"scope":{"sitemaps":{"enabled":true}}},
                 "coverage":{"urls":[]},"findings":[],
                 "sitemap":{"discoveryIncomplete":false,"urls":[],"documents":[
                   {"url":"https://example.test/a.xml","state":"PROCESSED","detail":null},
                   {"url":"https://example.test/b.xml","state":"PROCESSED","detail":null}]}}
                """;
        var before = (tools.jackson.databind.node.ObjectNode) mapper.readTree(base);
        before.set(
                "findings",
                mapper.readTree(
                        """
                        [
                          {"key":{"rule":"SITEMAP_DUPLICATE_URL","source":"https://example.test/item","target":"","qualifier":""},
                           "message":"Duplicate","evidence":{"sitemap":"https://example.test/a.xml","firstSitemap":"https://example.test/b.xml"}},
                          {"key":{"rule":"SITEMAP_INVALID_URL","source":"https://example.test/a.xml","target":"","qualifier":"invalid"},
                           "message":"Invalid","evidence":{}}
                        ]
                        """));
        var compare = CrawlComparison.standard();
        var complete =
                mapper.readTree(
                        base.replace(
                                "\"sitemaps\":",
                                "\"metadataThresholds\":{\"minTitle\":25},\"sitemaps\":"));
        assertEquals(
                2,
                compare.compare(before, complete).changes().stream()
                        .filter(change -> change.status() == CrawlComparison.Status.RESOLVED)
                        .count());
        assertEquals(
                2, compare.analyzeRegression(complete, before).confirmedRegressionKeys().size());
        var incomplete = mapper.readTree(base.replace("false", "true"));
        assertEquals(
                2,
                compare.compare(before, incomplete).changes().stream()
                        .filter(change -> change.status() == CrawlComparison.Status.UNVERIFIED)
                        .count());
        var missingDocument =
                mapper.readTree(
                        base.replace("https://example.test/b.xml", "https://example.test/c.xml"));
        assertEquals(
                CrawlComparison.Status.UNVERIFIED,
                status(compare.compare(before, missingDocument), "SITEMAP_DUPLICATE_URL"));
    }

    private static CrawlComparison.Status status(CrawlComparison.Result result, String rule) {
        return result.changes().stream()
                .filter(change -> change.key().rule().equals(rule))
                .findFirst()
                .orElseThrow()
                .status();
    }

    private static JsonNode report(CrawlResult result, CrawlScope scope) throws Exception {
        var output = new ByteArrayOutputStream();
        AuditJson.write(
                output,
                ORIGIN,
                result,
                ENGINE.audit(result, scope),
                new AuditJson.CrawlMetadata(
                        Instant.EPOCH,
                        Instant.EPOCH,
                        new AuditJson.Configuration(50, 100, 50, 100, scope)));
        return JsonMapper.builder().build().readTree(output.toByteArray());
    }

    private static CrawlEntry html(String path, String language, String head, String body)
            throws Exception {
        URI url = ORIGIN.resolve(path);
        String lang = language.isEmpty() ? "" : " lang='" + language + "'";
        String document =
                "<html" + lang + "><head>" + head + "</head><body>" + body + "</body></html>";
        return new CrawlEntry(
                url,
                new HtmlPageParser()
                        .parse(url, 200, "text/html", document.getBytes(StandardCharsets.UTF_8)),
                null);
    }

    private static CrawlEntry response(String path, int status) {
        return new CrawlEntry(
                ORIGIN.resolve(path),
                new PageInspection(status, "", "", List.of(), "", List.of(), false, List.of()),
                null);
    }

    private static CrawlEntry redirect(String path, String target) {
        return new CrawlEntry(
                ORIGIN.resolve(path),
                new PageInspection(
                        302,
                        "",
                        "",
                        List.of(),
                        "",
                        List.of(),
                        false,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        new PageInspection.UrlDeclaration(target, ORIGIN.resolve(target))),
                null);
    }
}
