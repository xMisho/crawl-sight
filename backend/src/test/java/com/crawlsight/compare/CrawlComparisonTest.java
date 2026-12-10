package com.crawlsight.compare;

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

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.crawlsight.compare.CrawlComparison.Status.NEW;
import static com.crawlsight.compare.CrawlComparison.Status.RESOLVED;
import static com.crawlsight.compare.CrawlComparison.Status.STILL_PRESENT;
import static com.crawlsight.compare.CrawlComparison.Status.UNVERIFIED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrawlComparisonTest {
    private static final URI ROOT = URI.create("https://example.test/");

    @TempDir
    Path directory;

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
        Path after = write("after.json", List.of(page(fixed, "Title", List.of()), page(still, "", List.of()),
                page(added, "", List.of()), new CrawlEntry(missing, null, "Fetch failed")),
                List.of(oldStill, newFinding));

        assertEquals(Map.of(oldFixed.key(), RESOLVED, oldStill.key(), STILL_PRESENT,
                oldMissing.key(), UNVERIFIED, newFinding.key(), NEW), statuses(before, after));
    }

    @Test
    void requiresObservationsOfBrokenLinkRemovalOrTargetRecovery() throws IOException {
        URI target = ROOT.resolve("gone");
        var brokenLink = new BrokenLinks.Finding(ROOT, target, 404);
        Path before = write("before.json", List.of(), List.of(brokenLink));
        var source = page(ROOT, "Source", List.of(target.toString()));
        Path absentTarget = write("absent.json", List.of(source), List.of());
        Path recoveredTarget = write("recovered.json", List.of(source, page(target, "Target", List.of())), List.of());
        Path removedLink = write("removed.json", List.of(page(ROOT, "Source", List.of())), List.of());
        assertEquals(UNVERIFIED, statuses(before, absentTarget).get(brokenLink.key()));
        assertEquals(RESOLVED, statuses(before, recoveredTarget).get(brokenLink.key()));
        assertEquals(RESOLVED, statuses(before, removedLink).get(brokenLink.key()));
    }

    @Test
    void distinguishesStillInvalidFromAnObservedCorrection() throws IOException {
        var declaration = new PageInspection.InvalidHreflang("en-UK", "/", "Reserved region");
        var invalid = new HreflangReciprocity.InvalidDeclaration(ROOT, declaration);
        Path before = write("before.json", List.of(), List.of(invalid));
        var observedInvalid = new PageInspection(200, "Title", "", List.of(), "", List.of(), true,
                List.of(), List.of(), List.of(declaration), List.of(), List.of(), null);
        Path insufficient = write("insufficient.json", List.of(new CrawlEntry(ROOT, observedInvalid, null)), List.of());
        Path fixed = write("fixed.json", List.of(page(ROOT, "Title", List.of())), List.of());

        assertEquals(UNVERIFIED, statuses(before, insufficient).get(invalid.key()));
        assertEquals(RESOLVED, statuses(before, fixed).get(invalid.key()));
    }

    @Test
    void rejectsUnsupportedReportVersion() throws IOException {
        Path before = write("before.json", List.of(), List.of());
        Path other = Files.writeString(directory.resolve("other.json"), "{\"schemaVersion\":2}");
        var failure = assertThrows(IOException.class, () -> CrawlComparison.compare(before, other));
        assertTrue(failure.getMessage().contains("schemaVersion 1"));
    }

    @Test
    void readsOlderVersionOneReportsAndDoesNotInferMissingEvidence() throws IOException {
        var original = new MissingPageTitle.Finding(ROOT);
        Path before = write("before.json", List.of(), List.of(original));
        Path after = Files.writeString(directory.resolve("older.json"), """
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

        assertNull(CrawlComparison.compare(before, sameOrigin).originMismatch());
        var result = CrawlComparison.compare(before, otherOrigin);
        assertEquals(new CrawlComparison.OriginMismatch(ROOT, URI.create("https://staging.example.test/")),
                result.originMismatch());
        assertTrue(result.changes().isEmpty());
    }

    private Path originReport(String name, String startUrl) throws IOException {
        return Files.writeString(directory.resolve(name), """
                {"schemaVersion":1, "startUrl":"%s", "findings":[], "coverage":{"urls":[]}}
                """.formatted(startUrl));
    }

    private Map<SeoFinding.Key, CrawlComparison.Status> statuses(Path before, Path after) throws IOException {
        return CrawlComparison.compare(before, after).changes().stream()
                .collect(Collectors.toMap(CrawlComparison.Change::key, CrawlComparison.Change::status));
    }

    private Path write(String name, List<CrawlEntry> entries, List<SeoFinding> findings) throws IOException {
        Path path = directory.resolve(name);
        AuditJson.write(path, ROOT, new CrawlResult(entries, 0, List.of(), null), findings,
                new AuditJson.CrawlMetadata(Instant.EPOCH, Instant.EPOCH, new AuditJson.Configuration(10, 10, 10, 1)));
        return path;
    }

    private static CrawlEntry page(URI url, String title, List<String> links) {
        return new CrawlEntry(url, new PageInspection(200, title, "", List.of(), "", links, true, List.of()), null);
    }
}
