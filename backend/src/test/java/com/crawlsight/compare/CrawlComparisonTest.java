package com.crawlsight.compare;

import static com.crawlsight.compare.CrawlComparison.Status.NEW;
import static com.crawlsight.compare.CrawlComparison.Status.RESOLVED;
import static com.crawlsight.compare.CrawlComparison.Status.STILL_PRESENT;
import static com.crawlsight.compare.CrawlComparison.Status.UNVERIFIED;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crawlsight.analysis.BrokenLinks;
import com.crawlsight.analysis.HreflangReciprocity;
import com.crawlsight.analysis.MissingPageTitle;
import com.crawlsight.crawler.SiteCrawler.CrawlEntry;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.export.AuditJson;
import com.crawlsight.model.PageInspection;
import com.crawlsight.model.SeoFinding;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

class CrawlComparisonTest {
    private static final URI ROOT = URI.create("https://example.test/");

    @TempDir Path directory;

    @Test
    void legacyUnicodeAliasesDoNotInventChanges() throws Exception {
        var json = JsonMapper.builder().build();
        String report =
"""
{"schemaVersion":1,"startUrl":"https://example.test/","coverage":{"urls":[
{"url":"https://example.test/","state":"FETCHED","statusCode":200,"html":{"internalLinks":["https://example.test/café"]}},
{"url":"https://example.test/café","state":"FETCHED","statusCode":404}]},
"findings":[{"key":{"rule":"BROKEN_INTERNAL_LINK","source":"https://example.test/","target":"https://example.test/café","qualifier":""},"message":"Broken","evidence":{}}]}
""";
        var before = json.readTree(report);
        var compare = CrawlComparison.standard();
        assertEquals(
                STILL_PRESENT,
                compare.compare(before, json.readTree(report.replace("café", "caf%c3%a9")))
                        .changes()
                        .getFirst()
                        .status());
        var mixed = (tools.jackson.databind.node.ObjectNode) json.readTree(report);
        mixed.set("findings", json.readTree("[]"));
        var rows = (tools.jackson.databind.node.ArrayNode) mixed.path("coverage").path("urls");
        rows.addObject()
                .put("url", "https://example.test/caf%C3%A9")
                .put("state", "FETCHED")
                .put("statusCode", 200);
        assertEquals(UNVERIFIED, compare.compare(before, mixed).changes().getFirst().status());
    }

    @Test
    void classifiesNewPersistentResolvedAndUnverifiedFindings() throws IOException {
        URI fixed = ROOT.resolve("fixed");
        URI still = ROOT.resolve("still");
        URI missing = ROOT.resolve("unvisited");
        URI added = ROOT.resolve("added");
        var oldFixed = new MissingPageTitle.Finding(fixed);
        var oldStill = new MissingPageTitle.Finding(still);
        var oldMissing = new MissingPageTitle.Finding(missing);
        var newFinding = new MissingPageTitle.Finding(added);

        Path before = write("before.json", List.of(), List.of(oldFixed, oldStill, oldMissing));
        Path after =
                write(
                        "after.json",
                        List.of(
                                page(fixed, "Title", List.of()),
                                page(still, "", List.of()),
                                page(added, "", List.of()),
                                new CrawlEntry(missing, null, "Fetch failed")),
                        List.of(oldStill, newFinding));

        assertEquals(
                Map.of(
                        oldFixed.key(),
                        RESOLVED,
                        oldStill.key(),
                        STILL_PRESENT,
                        oldMissing.key(),
                        UNVERIFIED,
                        newFinding.key(),
                        NEW),
                statuses(before, after));
    }

    @Test
    void requiresObservationsOfBrokenLinkRemovalOrTargetRecovery() throws IOException {
        URI target = ROOT.resolve("gone");
        var brokenLink = new BrokenLinks.Finding(ROOT, target, 404);
        Path before = write("before.json", List.of(), List.of(brokenLink));
        var source = page(ROOT, "Source", List.of(target.toString()));
        Path absentTarget = write("absent.json", List.of(source), List.of());
        Path recoveredTarget =
                write(
                        "recovered.json",
                        List.of(source, page(target, "Target", List.of())),
                        List.of());
        Path removedLink =
                write("removed.json", List.of(page(ROOT, "Source", List.of())), List.of());
        assertEquals(UNVERIFIED, statuses(before, absentTarget).get(brokenLink.key()));
        assertEquals(RESOLVED, statuses(before, recoveredTarget).get(brokenLink.key()));
        assertEquals(RESOLVED, statuses(before, removedLink).get(brokenLink.key()));
    }

    @Test
    void distinguishesStillInvalidFromAnObservedCorrection() throws IOException {
        var declaration = new PageInspection.InvalidHreflang("en-UK", "/", "Reserved region");
        var invalid = new HreflangReciprocity.InvalidDeclaration(ROOT, declaration);
        Path before = write("before.json", List.of(), List.of(invalid));
        var observedInvalid =
                new PageInspection(
                        200,
                        "Title",
                        "",
                        List.of(),
                        "",
                        List.of(),
                        true,
                        List.of(),
                        List.of(),
                        List.of(declaration),
                        List.of(),
                        List.of(),
                        null);
        Path insufficient =
                write(
                        "insufficient.json",
                        List.of(new CrawlEntry(ROOT, observedInvalid, null)),
                        List.of());
        Path fixed = write("fixed.json", List.of(page(ROOT, "Title", List.of())), List.of());

        assertEquals(UNVERIFIED, statuses(before, insufficient).get(invalid.key()));
        assertEquals(RESOLVED, statuses(before, fixed).get(invalid.key()));
    }

    @Test
    void rejectsUnsupportedReportVersion() throws IOException {
        Path before = write("before.json", List.of(), List.of());
        Path other = Files.writeString(directory.resolve("other.json"), "{\"schemaVersion\":2}");
        var failure =
                assertThrows(
                        IOException.class, () -> CrawlComparison.standard().compare(before, other));
        assertTrue(failure.getMessage().contains("schemaVersion 1"));
    }

    @Test
    void readsOlderVersionOneReportsAndDoesNotInferMissingEvidence() throws IOException {
        var original = new MissingPageTitle.Finding(ROOT);
        Path before = write("before.json", List.of(), List.of(original));
        Path after =
                Files.writeString(
                        directory.resolve("older.json"),
                        """
                        {"schemaVersion":1, "findings":[], "coverage":{"urls":[{
                          "url":"https://example.test/", "state":"FETCHED", "statusCode":200, "html":{}
                        }]}}
                        """);

        assertEquals(UNVERIFIED, statuses(before, after).get(original.key()));
    }

    @Test
    void warnsForDifferentOriginsButAcceptsDifferentPathsOnTheSameOrigin() throws IOException {
        Path before = originReport("before.json", "https://example.test/en");
        Path sameOrigin = originReport("same.json", "https://EXAMPLE.test:443/tr");
        Path otherOrigin = originReport("other.json", "https://staging.example.test/en");

        assertNull(CrawlComparison.standard().compare(before, sameOrigin).originMismatch());
        var result = CrawlComparison.standard().compare(before, otherOrigin);
        assertEquals(
                new CrawlComparison.OriginMismatch(
                        ROOT, URI.create("https://staging.example.test/")),
                result.originMismatch());
        assertTrue(result.changes().isEmpty());
    }

    @Test
    void unverifiedLegacyFindingCannotBecomeAPersistentIssueOrVerifiedFix() {
        var json = JsonMapper.builder().build();
        var before =
                json.readTree(
                        """
                        {"schemaVersion":1,"coverage":{"urls":[]},"findings":[{
                          "key":{"rule":"HREFLANG_RECIPROCITY","source":"https://example.test/","target":"https://example.test/fr","qualifier":"fr"},
                          "message":"target not verified"}]}
                        """);
        var after =
                json.readTree(
                        """
                        {"schemaVersion":1,"coverage":{"urls":[]},"findings":[]}
                        """);
        var comparison =
                new CrawlComparison(Map.of("HREFLANG_RECIPROCITY", (finding, coverage) -> true));
        assertEquals(UNVERIFIED, comparison.compare(before, after).changes().getFirst().status());
        assertEquals(UNVERIFIED, comparison.compare(before, before).changes().getFirst().status());
    }

    @Test
    void registeredVerifierCanUsePriorFindingEvidence() {
        var json = JsonMapper.builder().build();
        var before =
                json.readTree(
                        """
                        {"schemaVersion":1,"coverage":{"urls":[]},"findings":[{
                          "key":{"rule":"CUSTOM","source":"https://example.test/","target":"","qualifier":""},
                          "message":"Example finding","severity":"LOW","category":"ON_PAGE",
                          "evidence":{"expectedTitle":"Updated title"}
                        }]}
                        """);
        var after =
                json.readTree(
                        """
                        {"schemaVersion":1,"findings":[],"coverage":{"urls":[{
                          "url":"https://example.test/","state":"FETCHED","statusCode":200,
                          "html":{"title":"Updated title"}
                        }]}}
                        """);
        var comparison =
                new CrawlComparison(
                        Map.of(
                                "CUSTOM",
                                (finding, coverage) -> {
                                    var html = coverage.successfulHtml(finding.key().source());
                                    return html != null
                                            && html.path("title")
                                                    .asString()
                                                    .equals(
                                                            finding.evidence()
                                                                    .path("expectedTitle")
                                                                    .asString());
                                }));

        assertEquals(
                UNVERIFIED,
                CrawlComparison.standard().compare(before, after).changes().getFirst().status());
        var resolved = comparison.compare(before, after).changes().getFirst();
        assertEquals(RESOLVED, resolved.status());
        assertEquals("LOW", resolved.severity());
        assertEquals("ON_PAGE", resolved.category());
    }

    @Test
    void olderFindingsWithoutClassificationRemainComparable() {
        var json = JsonMapper.builder().build();
        var older =
                json.readTree(
                        """
                        {"schemaVersion":1,"coverage":{"urls":[]},"findings":[{
                          "key":{"rule":"MISSING_PAGE_TITLE","source":"https://example.test/","target":"","qualifier":""},
                          "message":"Missing page title","evidence":{}
                        }]}
                        """);

        var unchanged = CrawlComparison.standard().compare(older, older).changes().getFirst();

        assertEquals(STILL_PRESENT, unchanged.status());
        assertNull(unchanged.severity());
        assertNull(unchanged.category());
    }

    private Path originReport(String name, String startUrl) throws IOException {
        return Files.writeString(
                directory.resolve(name),
                """
                {"schemaVersion":1, "startUrl":"%s", "findings":[], "coverage":{"urls":[]}}
                """
                        .formatted(startUrl));
    }

    private Map<SeoFinding.Key, CrawlComparison.Status> statuses(Path before, Path after)
            throws IOException {
        return CrawlComparison.standard().compare(before, after).changes().stream()
                .collect(
                        Collectors.toMap(
                                CrawlComparison.Change::key, CrawlComparison.Change::status));
    }

    private Path write(String name, List<CrawlEntry> entries, List<SeoFinding> findings)
            throws IOException {
        Path path = directory.resolve(name);
        AuditJson.write(
                path,
                ROOT,
                new CrawlResult(entries, 0, List.of(), null),
                findings,
                new AuditJson.CrawlMetadata(
                        Instant.EPOCH, Instant.EPOCH, new AuditJson.Configuration(10, 10, 10, 1)));
        return path;
    }

    private static CrawlEntry page(URI url, String title, List<String> links) {
        return new CrawlEntry(
                url,
                new PageInspection(200, title, "", List.of(), "", links, true, List.of()),
                null);
    }
}
