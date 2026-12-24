package com.crawlsight.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crawlsight.analysis.BrokenLinks;
import com.crawlsight.analysis.HreflangReciprocity;
import com.crawlsight.analysis.MissingPageTitle;
import com.crawlsight.crawler.SiteCrawler.CrawlEntry;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.model.PageInspection;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

class AuditJsonTest {
    private static final URI ROOT = URI.create("https://example.test/");

    private static final AuditJson.CrawlMetadata METADATA =
            new AuditJson.CrawlMetadata(
                    Instant.parse("2026-12-09T10:00:00Z"),
                    Instant.parse("2026-12-09T10:00:01Z"),
                    new AuditJson.Configuration(10, 50, 20, 100));

    @TempDir Path directory;

    @Test
    void exportsFindingKeysRuleEvidenceAndCoverageStates() throws Exception {
        URI missing = ROOT.resolve("missing");
        URI failed = ROOT.resolve("failed");
        URI skipped = ROOT.resolve("private");
        URI pending = ROOT.resolve("pending");
        var invalid =
                new PageInspection.InvalidHreflang("en_US", "bad\"url", "Malformed declaration");
        var page =
                new PageInspection(
                        200,
                        "",
                        "",
                        List.of(),
                        "",
                        List.of(missing.toString()),
                        true,
                        List.of(),
                        List.of(),
                        List.of(invalid),
                        List.of(),
                        List.of(),
                        null);
        var notFound = new PageInspection(404, "", "", List.of(), "", List.of(), false, List.of());
        var crawl =
                new CrawlResult(
                        List.of(
                                new CrawlEntry(ROOT, page, null),
                                new CrawlEntry(missing, notFound, null),
                                new CrawlEntry(failed, null, "Connection failed")),
                        1,
                        List.of(skipped),
                        null,
                        5,
                        true,
                        true,
                        List.of(pending));

        Path output = directory.resolve("audit.json");
        AuditJson.write(
                output,
                ROOT,
                crawl,
                List.of(
                        new MissingPageTitle.Finding(ROOT),
                        new BrokenLinks.Finding(ROOT, missing, 404),
                        new HreflangReciprocity.InvalidDeclaration(ROOT, invalid)),
                METADATA);
        var report = JsonMapper.builder().build().readTree(Files.readString(output));

        assertEquals(1, report.path("schemaVersion").asInt());
        assertEquals(ROOT.toString(), report.path("startUrl").asString());
        assertEquals("2026-12-09T10:00:00Z", report.path("startedAt").asString());
        assertEquals("2026-12-09T10:00:01Z", report.path("finishedAt").asString());
        assertEquals(10, report.at("/configuration/maxPages").asInt());
        assertEquals(50, report.at("/configuration/maxDiscoveredUrls").asInt());
        assertEquals(20, report.at("/configuration/maxPendingUrls").asInt());
        assertEquals(100, report.at("/configuration/delayMillis").asInt());
        assertEquals("MISSING_PAGE_TITLE", report.at("/findings/0/key/rule").asString());
        assertEquals(missing.toString(), report.at("/findings/1/key/target").asString());
        assertEquals("MEDIUM", report.at("/findings/0/severity").asString());
        assertEquals("ON_PAGE", report.at("/findings/0/category").asString());
        assertEquals("INTERNAL_LINKS", report.at("/findings/1/category").asString());
        assertEquals(404, report.at("/findings/1/evidence/statusCode").asInt());
        assertEquals("bad\"url", report.at("/findings/2/evidence/href").asString());
        assertEquals(5, report.at("/coverage/discoveredUrls").asInt());
        assertTrue(report.at("/coverage/discoveryTruncated").asBoolean());
        assertTrue(report.at("/coverage/queueTruncated").asBoolean());
        assertEquals("FETCHED", report.at("/coverage/urls/0/state").asString());
        assertEquals(
                missing.toString(), report.at("/coverage/urls/0/html/internalLinks/0").asString());
        assertEquals(404, report.at("/coverage/urls/1/statusCode").asInt());
        assertEquals("FETCH_ERROR", report.at("/coverage/urls/2/state").asString());
        assertEquals("Connection failed", report.at("/coverage/urls/2/fetchError").asString());
        assertEquals("SKIPPED_ROBOTS", report.at("/coverage/urls/3/state").asString());
        assertEquals("UNVISITED", report.at("/coverage/urls/4/state").asString());
        assertEquals(pending.toString(), report.at("/coverage/urls/4/url").asString());
    }

    @Test
    void preservesExistingReport() throws Exception {
        Path output = Files.writeString(directory.resolve("audit.json"), "existing report");
        var crawl = new CrawlResult(List.of(), 0, List.of(ROOT), "HTTP 503");
        assertThrows(
                FileAlreadyExistsException.class,
                () -> AuditJson.write(output, ROOT, crawl, List.of(), METADATA));
        assertEquals("existing report", Files.readString(output));
    }
}
