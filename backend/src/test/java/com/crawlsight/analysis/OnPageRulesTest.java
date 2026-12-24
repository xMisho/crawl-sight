package com.crawlsight.analysis;

import static com.crawlsight.compare.CrawlComparison.Status.NEW;
import static com.crawlsight.compare.CrawlComparison.Status.RESOLVED;
import static com.crawlsight.compare.CrawlComparison.Status.STILL_PRESENT;
import static com.crawlsight.compare.CrawlComparison.Status.UNVERIFIED;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.crawlsight.compare.CrawlComparison;
import com.crawlsight.crawler.SiteCrawler.CrawlEntry;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.export.AuditJson;
import com.crawlsight.inspection.HtmlPageParser;
import com.crawlsight.model.PageInspection;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

class OnPageRulesTest {
    private static final URI ROOT = URI.create("https://example.test/");
    private final HtmlPageParser parser = new HtmlPageParser();
    private final SeoAuditEngine engine =
            new SeoAuditEngine(List.of(new ConflictingCanonicals(), new DuplicatePageTitles()));
    private final CrawlComparison comparison = CrawlComparison.standard();

    @TempDir Path directory;

    @Test
    void reportsDistinctCanonicalDestinationsFromSuccessfulHtml() throws IOException {
        String repeated =
                canonical("/a")
                        + canonical("https://EXAMPLE.test:443/a#fragment")
                        + canonical("mailto:user@example.test");
        String conflict = repeated + canonical("https://other.test/b");
        var report =
                report(
                        "canonical",
                        page("source", 200, conflict),
                        page("repeated", 200, repeated),
                        page("error", 404, conflict),
                        entry("document.pdf", 200, "application/pdf", conflict));

        var findings = report.path("findings");
        assertEquals(1, findings.size());
        var finding = findings.get(0);
        assertEquals(ConflictingCanonicals.RULE_ID, finding.path("key").path("rule").asString());
        assertEquals(
                ROOT.resolve("source").toString(), finding.path("key").path("source").asString());
        assertEquals(
                List.of("https://example.test/a", "https://other.test/b"),
                finding.path("evidence").path("destinations").values().stream()
                        .map(node -> node.asString())
                        .toList());
    }

    @Test
    void verifiesCanonicalResolutionOnlyWithExplicitCanonicalEvidence() throws IOException {
        var before = report("before", page("source", 200, canonical("/a") + canonical("/b")));
        var after = report("after", page("source", 200, canonical("/a")));
        assertEquals(RESOLVED, comparison.compare(before, after).changes().getFirst().status());

        var observation = (ObjectNode) after.path("coverage").path("urls").get(0).path("html");
        observation.remove("canonicalDestinations");
        assertEquals(UNVERIFIED, comparison.compare(before, after).changes().getFirst().status());
        assertEquals(
                UNVERIFIED,
                comparison
                        .compare(before, report("http-error", page("source", 404, canonical("/a"))))
                        .changes()
                        .getFirst()
                        .status());
    }

    @Test
    void groupsMatchingNonblankTitlesAndKeepsKeysStableWhenMembershipChanges() throws IOException {
        var before =
                report(
                        "duplicate",
                        page("b", 200, "<title>Shared title</title>"),
                        page("a", 200, "<title>Shared   title</title>"),
                        page("case", 200, "<title>shared title</title>"),
                        page("blank", 200, "<title> </title>"),
                        page("missing", 200, ""),
                        page("error", 404, "<title>Shared title</title>"),
                        entry(
                                "document.pdf",
                                200,
                                "application/pdf",
                                "<title>Shared title</title>"));
        var findings = before.path("findings");
        assertEquals(1, findings.size());
        var evidence = findings.get(0).path("evidence");
        assertEquals("Shared title", evidence.path("title").asString());
        assertEquals(
                List.of(ROOT.resolve("a").toString(), ROOT.resolve("b").toString()),
                evidence.path("urls").values().stream().map(node -> node.asString()).toList());

        var after =
                report(
                        "membership",
                        page("b", 200, "<title>Shared title</title>"),
                        page("c", 200, "<title>Shared title</title>"));
        assertEquals(
                STILL_PRESENT, comparison.compare(before, after).changes().getFirst().status());

        var older = report("older");
        ((ObjectNode) older).remove("configuration");
        assertEquals(NEW, comparison.compare(older, before).changes().getFirst().status());
    }

    @Test
    void requiresAllPreviouslyAffectedPagesToVerifyDuplicateTitleResolution() throws IOException {
        var a = page("a", 200, "<title>Duplicate</title>");
        var before = report("before", a, page("b", 200, "<title>Duplicate</title>"));
        var fixed = report("fixed", a, page("b", 200, "<title>Unique</title>"));
        assertEquals(RESOLVED, comparison.compare(before, fixed).changes().getFirst().status());

        var skipped = report("partial", a);
        assertEquals(UNVERIFIED, comparison.compare(before, skipped).changes().getFirst().status());

        var failed =
                report("failed", a, new CrawlEntry(ROOT.resolve("b"), null, "Connection failed"));
        assertEquals(UNVERIFIED, comparison.compare(before, failed).changes().getFirst().status());
    }

    @Test
    void detectsFiveOnPageRulesAndRequiresEvidenceToVerifyFixes() throws IOException {
        var rules = new SeoAuditEngine(List.of(new OnPageElements()));
        var before =
                report(
                        "elements-before",
                        rules,
                        elements("a", 200, "Shared", "<h1>Primary</h1><h1></h1>", canonical("/a")),
                        elements("b", 200, "Shared", "<h1>One</h1>", canonical("/b")),
                        elements("c", 200, "  ", "<h2>Subheading</h2>", ""),
                        elements("error", 404, "Shared", "", ""),
                        entry("pdf", 200, "application/pdf", "PDF"),
                        new CrawlEntry(ROOT.resolve("failed"), null, "Connection failed"));
        var findings = before.path("findings");
        assertEquals(
                List.of(
                        "DUPLICATE_META_DESCRIPTION",
                        "MISSING_CANONICAL",
                        "MISSING_H1",
                        "MISSING_META_DESCRIPTION",
                        "MULTIPLE_H1"),
                findings.values().stream()
                        .map(finding -> finding.at("/key/rule").asString())
                        .toList());
        assertEquals("Shared", findings.get(0).at("/evidence/description").asString());
        assertEquals(
                List.of(ROOT.resolve("a").toString(), ROOT.resolve("b").toString()),
                findings.get(0).at("/evidence/urls").values().stream()
                        .map(node -> node.asString())
                        .toList());
        assertEquals(2, findings.get(4).at("/evidence/h1Headings").size());
        assertEquals("", findings.get(4).at("/evidence/h1Headings/1").asString());

        var a = elements("a", 200, "Shared", "<h1>Primary</h1>", canonical("/a"));
        var b = elements("b", 200, "Unique", "<h1>One</h1>", canonical("/b"));
        var c = elements("c", 200, "New description", "<h1>Main</h1>", canonical("/c"));
        var after = report("elements-after", rules, a, b, c);
        assertEquals(0, after.path("findings").size());
        assertEquals(
                List.of(RESOLVED, RESOLVED, RESOLVED, RESOLVED, RESOLVED),
                comparison.compare(before, after).changes().stream()
                        .map(CrawlComparison.Change::status)
                        .toList());

        var partial = report("elements-partial", rules, a, c);
        assertEquals(
                UNVERIFIED,
                comparison.compare(before, partial).changes().stream()
                        .filter(
                                change ->
                                        change.key()
                                                .rule()
                                                .equals(OnPageElements.DUPLICATE_META_DESCRIPTION))
                        .findFirst()
                        .orElseThrow()
                        .status());
        for (var coverage : after.at("/coverage/urls")) {
            ((ObjectNode) coverage.path("html"))
                    .remove(List.of("metaDescription", "h1Headings", "canonicalDeclarations"));
        }
        assertEquals(
                List.of(UNVERIFIED, UNVERIFIED, UNVERIFIED, UNVERIFIED, UNVERIFIED),
                comparison.compare(before, after).changes().stream()
                        .map(CrawlComparison.Change::status)
                        .toList());
    }

    @Test
    void distinguishesBlankDescriptionsAndAbsentCanonicalTags() throws IOException {
        var rules = new SeoAuditEngine(List.of(new OnPageElements()));
        var report =
                report(
                        "elements-edge",
                        rules,
                        elements("missing", 200, null, "<h1></h1>", canonical("")),
                        elements(
                                "first",
                                200,
                                "Different case",
                                "<h1>Main</h1>",
                                canonical("/first")),
                        elements(
                                "second",
                                200,
                                "different case",
                                "<h1>Main</h1>",
                                canonical("/second")));
        assertEquals(
                List.of("MISSING_META_DESCRIPTION"),
                report.path("findings").values().stream()
                        .map(finding -> finding.at("/key/rule").asString())
                        .toList());
    }

    @Test
    void verifiesIndexabilityAndHreflangOnlyWithExplicitObservations() throws IOException {
        var rules = new SeoAuditEngine(List.of(new Indexability(), new HreflangDeclarations()));
        var before =
                report(
                        "directives-before",
                        rules,
                        page(
                                "en",
                                200,
                                "<meta name='robots' content='index, none'>"
                                        + alternate("FR", "/fr")
                                        + alternate("fr", "/fr-ca")
                                        + alternate("fr", "/fr#top")),
                        page("fr", 200, alternate("fr", "/fr")),
                        page(
                                "error",
                                503,
                                "<meta name='robots' content='noindex'>" + alternate("fr", "/fr")));
        assertEquals(
                List.of(
                        "CONFLICTING_HREFLANG",
                        "CONFLICTING_INDEXABILITY",
                        "MISSING_HREFLANG_SELF_REFERENCE",
                        "NOINDEX"),
                before.path("findings").values().stream()
                        .map(finding -> finding.at("/key/rule").asString())
                        .toList());
        assertEquals(2, before.at("/findings/0/evidence/destinations").size());
        assertEquals("fr", before.at("/findings/0/key/qualifier").asString());

        var after =
                report(
                        "directives-after",
                        rules,
                        page(
                                "en",
                                200,
                                "<meta name='robots' content='index'>"
                                        + alternate("en", "/en")
                                        + alternate("fr", "/fr")),
                        page("fr", 200, alternate("fr", "/fr")));
        assertEquals(0, after.path("findings").size());
        assertEquals(
                List.of(RESOLVED, RESOLVED, RESOLVED, RESOLVED),
                comparison.compare(before, after).changes().stream()
                        .map(CrawlComparison.Change::status)
                        .toList());

        ((ObjectNode) after.at("/coverage/urls/0/html"))
                .remove(List.of("metaRobots", "xRobotsTags", "hreflang"));
        assertEquals(
                List.of(UNVERIFIED, UNVERIFIED, UNVERIFIED, UNVERIFIED),
                comparison.compare(before, after).changes().stream()
                        .map(CrawlComparison.Change::status)
                        .toList());
    }

    @Test
    void combinesGooglebotAndGenericMetadataWithoutApplyingOtherBotRestrictions()
            throws IOException {
        var engine = new SeoAuditEngine(List.of(new Indexability()));
        var result =
                report(
                        "googlebot",
                        engine,
                        page(
                                "scoped",
                                200,
                                "<meta name='robots' content='index'><meta name='GoOgLeBoT'"
                                        + " content='follow, NONE'>"),
                        page(
                                "other",
                                200,
                                "<meta name='bingbot' content='noindex'><meta name='googlebot-news'"
                                        + " content='noindex'>"));
        assertEquals(
                List.of("CONFLICTING_INDEXABILITY", "NOINDEX"),
                result.path("findings").values().stream()
                        .map(f -> f.at("/key/rule").asString())
                        .sorted()
                        .toList());
        assertEquals(
                "googlebot: follow, NONE",
                result.at("/findings/0/evidence/metaRobots/1").asString());
        assertEquals(
                new Indexability.Directives(false, false),
                Indexability.directives(
                        List.of("googlebot: index"), List.of("bingbot: nofollow, noindex")));
        assertEquals(
                new Indexability.Directives(true, true),
                Indexability.directives(
                        List.of("googlebot: index"), List.of("bingbot: noindex", "noindex")));
    }

    @Test
    void distinguishesCrawlerScopesAndRecognizesGenericDirectives() {
        assertEquals(
                new Indexability.Directives(true, false),
                Indexability.directives(
                        List.of(), List.of("googlebot: nofollow, NoIndex", "bingbot: index")));
        assertEquals(
                new Indexability.Directives(true, true),
                Indexability.directives(
                        List.of("all"), List.of("googlebot: max-snippet:20, noindex")));
        assertEquals(
                new Indexability.Directives(false, false),
                Indexability.directives(
                        List.of("nofollow"),
                        List.of("unavailable_after: Wed, 03 Dec 2025 13:00:00 GMT")));
    }

    @Test
    void checksObservedDestinationErrorsAndRedirectsAndVerifiesRetainedReferences()
            throws IOException {
        var rules = new SeoAuditEngine(List.of(new DestinationHealth()));
        var source =
                entry(
                        "source",
                        200,
                        "text/html",
                        "<head>"
                                + canonical("/gone")
                                + canonical("/moved")
                                + canonical("/unseen")
                                + alternate("tr", "/gone")
                                + alternate("de", "/unseen")
                                + "</head><body><a href='/moved'>Moved</a><a"
                                + " href='/unseen'>Unseen</a></body>");
        var redirected =
                new CrawlEntry(
                        ROOT.resolve("moved"),
                        new PageInspection(
                                308,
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
                                new PageInspection.UrlDeclaration("/live", ROOT.resolve("live"))),
                        null);
        var before =
                report("destinations-before", rules, source, page("gone", 503, ""), redirected);
        var findings = before.path("findings");
        assertEquals(
                List.of(
                        "CANONICAL_TARGET_ERROR",
                        "CANONICAL_TARGET_REDIRECT",
                        "HREFLANG_TARGET_ERROR",
                        "INTERNAL_LINK_REDIRECT"),
                findings.values().stream()
                        .map(finding -> finding.at("/key/rule").asString())
                        .toList());
        assertEquals(503, findings.get(0).at("/evidence/statusCode").asInt());
        assertEquals("/live", findings.get(3).at("/evidence/redirectLocation/rawValue").asString());
        assertEquals("/live", before.at("/coverage/urls/2/redirectLocation/rawValue").asString());

        var after =
                report(
                        "destinations-after",
                        rules,
                        source,
                        page("gone", 200, ""),
                        page("moved", 200, ""));
        assertEquals(
                List.of(RESOLVED, RESOLVED, RESOLVED, RESOLVED),
                comparison.compare(before, after).changes().stream()
                        .map(CrawlComparison.Change::status)
                        .toList());
        var partial =
                report(
                        "destinations-partial",
                        rules,
                        source,
                        new CrawlEntry(ROOT.resolve("gone"), null, "Connection failed"));
        assertEquals(
                List.of(UNVERIFIED, UNVERIFIED, UNVERIFIED, UNVERIFIED),
                comparison.compare(before, partial).changes().stream()
                        .map(CrawlComparison.Change::status)
                        .toList());

        var removed = report("destinations-removed", rules, page("source", 200, ""));
        assertEquals(
                List.of(RESOLVED, RESOLVED, RESOLVED, RESOLVED),
                comparison.compare(before, removed).changes().stream()
                        .map(CrawlComparison.Change::status)
                        .toList());
    }

    private static String alternate(String language, String href) {
        return "<link rel='alternate' hreflang='" + language + "' href='" + href + "'>";
    }

    private CrawlEntry elements(
            String path, int status, String description, String headings, String canonicalTag)
            throws IOException {
        String meta =
                description == null
                        ? ""
                        : "<meta name=\"description\" content=\"" + description + "\">";
        return entry(
                path,
                status,
                "text/html",
                "<html><head>"
                        + meta
                        + canonicalTag
                        + "</head><body>"
                        + headings
                        + "</body></html>");
    }

    private ObjectNode report(String name, CrawlEntry... entries) throws IOException {
        return report(name, engine, entries);
    }

    private ObjectNode report(String name, SeoAuditEngine rules, CrawlEntry... entries)
            throws IOException {
        var crawl = new CrawlResult(List.of(entries), 0, List.of(), null);
        var metadata =
                new AuditJson.CrawlMetadata(
                        Instant.EPOCH, Instant.EPOCH, new AuditJson.Configuration(20, 100, 100, 0));
        Path path = directory.resolve(name + ".json");
        AuditJson.write(path, ROOT, crawl, rules.audit(crawl), metadata);
        return (ObjectNode) JsonMapper.builder().build().readTree(path);
    }

    private CrawlEntry page(String path, int status, String head) throws IOException {
        return entry(path, status, "text/html", "<html><head>" + head + "</head></html>");
    }

    private CrawlEntry entry(String path, int status, String contentType, String body)
            throws IOException {
        URI url = ROOT.resolve(path);
        return new CrawlEntry(
                url,
                parser.parse(url, status, contentType, body.getBytes(StandardCharsets.UTF_8)),
                null);
    }

    private static String canonical(String href) {
        return "<link rel=\"canonical\" href=\"" + href + "\">";
    }
}
