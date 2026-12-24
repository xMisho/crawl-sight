package com.crawlsight.analysis;

import static org.junit.jupiter.api.Assertions.*;

import com.crawlsight.crawler.LinkArchitecture;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

class ArchitectureAuditTest {
    private static final URI ROOT = URI.create("https://example.test/");
    private static final URI SECTION = ROOT.resolve("section");
    private static final URI DETAIL = ROOT.resolve("detail");
    private static final URI ORPHAN = ROOT.resolve("orphan");

    @Test
    void emitsFiveKindsOfEvidenceAndSuppressesCoverageDependentFindingsWhenIncomplete() {
        var pages =
                List.of(
                        page(ROOT, 0, 0, null),
                        page(SECTION, 1, 1, null),
                        page(DETAIL, 2, 1, null),
                        page(ORPHAN, null, 0, "POTENTIAL_ORPHAN"));
        var edges =
                List.of(
                        new LinkArchitecture.Edge(ROOT, SECTION, 2, 1, List.of()),
                        new LinkArchitecture.Edge(SECTION, DETAIL, 1, 0, List.of()));
        var graph =
                new LinkArchitecture(List.of(ROOT), 1, false, false, Map.of(), null, pages, edges);
        var results = ArchitectureAudit.evaluate(graph);
        assertEquals(
                java.util.Set.of(
                        "POTENTIAL_ORPHAN_PAGE",
                        "EXCESSIVE_CRAWL_DEPTH",
                        "FEW_INCOMING_INTERNAL_LINKS",
                        "EMPTY_INTERNAL_LINK_ANCHOR",
                        "INTERNAL_LINKING_OPPORTUNITY"),
                results.stream().map(f -> f.key().rule()).collect(Collectors.toSet()));
        assertTrue(
                results.stream().allMatch(f -> !f.evidence().isEmpty() && !f.message().isBlank()));

        var partial =
                new LinkArchitecture(
                        List.of(ROOT),
                        1,
                        false,
                        true,
                        Map.of(),
                        null,
                        List.of(
                                pages.get(0),
                                pages.get(1),
                                pages.get(2),
                                page(ORPHAN, null, 0, "INSUFFICIENT_EVIDENCE")),
                        edges);
        var observed = ArchitectureAudit.evaluate(partial);
        assertEquals(1, observed.size());
        assertEquals("EMPTY_INTERNAL_LINK_ANCHOR", observed.getFirst().key().rule());
    }

    private static LinkArchitecture.Page page(URI url, Integer depth, int incoming, String orphan) {
        return new LinkArchitecture.Page(url, true, depth, incoming, incoming, 0, 0, orphan);
    }
}
