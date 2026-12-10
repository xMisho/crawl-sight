package com.crawlsight.analysis;

import com.crawlsight.compare.CrawlComparison;
import com.crawlsight.crawler.SiteCrawler.CrawlEntry;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.export.AuditJson;
import com.crawlsight.inspection.HtmlPageParser;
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

import static com.crawlsight.compare.CrawlComparison.Status.NEW;
import static com.crawlsight.compare.CrawlComparison.Status.RESOLVED;
import static com.crawlsight.compare.CrawlComparison.Status.STILL_PRESENT;
import static com.crawlsight.compare.CrawlComparison.Status.UNVERIFIED;
import static org.junit.jupiter.api.Assertions.assertEquals;

class OnPageRulesTest {
    private static final URI ROOT = URI.create("https://example.test/");
    private final HtmlPageParser parser = new HtmlPageParser();
    private final SeoAuditEngine engine = new SeoAuditEngine(List.of(
            new ConflictingCanonicals(), new DuplicatePageTitles()));
    private final CrawlComparison comparison = CrawlComparison.standard();

    @TempDir
    Path directory;

    @Test
    void reportsDistinctCanonicalDestinationsFromSuccessfulHtml() throws IOException {
        String repeated = canonical("/a") + canonical("https://EXAMPLE.test:443/a#fragment")
                + canonical("mailto:user@example.test");
        String conflict = repeated + canonical("https://other.test/b");
        var report = report("canonical", page("source", 200, conflict),
                page("repeated", 200, repeated), page("error", 404, conflict),
                entry("document.pdf", 200, "application/pdf", conflict));

        var findings = report.path("findings");
        assertEquals(1, findings.size());
        var finding = findings.get(0);
        assertEquals(ConflictingCanonicals.RULE_ID, finding.path("key").path("rule").asString());
        assertEquals(ROOT.resolve("source").toString(), finding.path("key").path("source").asString());
        assertEquals(List.of("https://example.test/a", "https://other.test/b"),
                finding.path("evidence").path("destinations").values().stream().map(node -> node.asString()).toList());
    }

    @Test
    void verifiesCanonicalResolutionOnlyWithExplicitCanonicalEvidence() throws IOException {
        var before = report("before", page("source", 200, canonical("/a") + canonical("/b")));
        var after = report("after", page("source", 200, canonical("/a")));
        assertEquals(RESOLVED, comparison.compare(before, after).changes().getFirst().status());

        var observation = (ObjectNode) after.path("coverage").path("urls").get(0).path("html");
        observation.remove("canonicalDestinations");
        assertEquals(UNVERIFIED, comparison.compare(before, after).changes().getFirst().status());
        assertEquals(UNVERIFIED, comparison.compare(before,
                report("http-error", page("source", 404, canonical("/a")))).changes().getFirst().status());
    }

    @Test
    void groupsMatchingNonblankTitlesAndKeepsKeysStableWhenMembershipChanges() throws IOException {
        var before = report("duplicate", page("b", 200, "<title>Shared title</title>"),
                page("a", 200, "<title>Shared   title</title>"),
                page("case", 200, "<title>shared title</title>"),
                page("blank", 200, "<title> </title>"), page("missing", 200, ""),
                page("error", 404, "<title>Shared title</title>"),
                entry("document.pdf", 200, "application/pdf", "<title>Shared title</title>"));
        var findings = before.path("findings");
        assertEquals(1, findings.size());
        var evidence = findings.get(0).path("evidence");
        assertEquals("Shared title", evidence.path("title").asString());
        assertEquals(List.of(ROOT.resolve("a").toString(), ROOT.resolve("b").toString()),
                evidence.path("urls").values().stream().map(node -> node.asString()).toList());

        var after = report("membership", page("b", 200, "<title>Shared title</title>"),
                page("c", 200, "<title>Shared title</title>"));
        assertEquals(STILL_PRESENT, comparison.compare(before, after).changes().getFirst().status());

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

        var failed = report("failed", a, new CrawlEntry(ROOT.resolve("b"), null, "Connection failed"));
        assertEquals(UNVERIFIED, comparison.compare(before, failed).changes().getFirst().status());
    }

    private ObjectNode report(String name, CrawlEntry... entries) throws IOException {
        var crawl = new CrawlResult(List.of(entries), 0, List.of(), null);
        var metadata = new AuditJson.CrawlMetadata(Instant.EPOCH, Instant.EPOCH,
                new AuditJson.Configuration(20, 100, 100, 0));
        Path path = directory.resolve(name + ".json");
        AuditJson.write(path, ROOT, crawl, engine.audit(crawl), metadata);
        return (ObjectNode) JsonMapper.builder().build().readTree(path);
    }

    private CrawlEntry page(String path, int status, String head) throws IOException {
        return entry(path, status, "text/html", "<html><head>" + head + "</head></html>");
    }

    private CrawlEntry entry(String path, int status, String contentType, String body) throws IOException {
        URI url = ROOT.resolve(path);
        return new CrawlEntry(url, parser.parse(url, status, contentType, body.getBytes(StandardCharsets.UTF_8)), null);
    }

    private static String canonical(String href) {
        return "<link rel=\"canonical\" href=\"" + href + "\">";
    }
}
