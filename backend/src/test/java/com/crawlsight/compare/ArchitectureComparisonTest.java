package com.crawlsight.compare;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ArchitectureComparisonTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String FINDING =
            """
            {"key":{"rule":"EMPTY_INTERNAL_LINK_ANCHOR","source":"https://example.test/",
            "target":"https://example.test/guide","qualifier":""},"message":"Give the link a name."}
            """;

    @Test
    void verifiesAnObservedAnchorFixAndRequiresComparableEvidence() {
        var comparison = CrawlComparison.standard();
        var before = report(true, false, 3, true);
        var after = report(false, false, 3, true);
        assertEquals(
                CrawlComparison.Status.RESOLVED,
                comparison.compare(before, after).changes().getFirst().status());
        assertEquals(
                1, comparison.analyzeRegression(after, before).confirmedRegressionKeys().size());
        for (var evidence :
                new JsonNode[] {
                    report(false, true, 3, true),
                    report(false, false, 4, true),
                    report(false, false, 3, false)
                }) {
            assertEquals(
                    CrawlComparison.Status.UNVERIFIED,
                    comparison.compare(before, evidence).changes().getFirst().status());
            assertTrue(
                    comparison
                            .analyzeRegression(evidence, before)
                            .confirmedRegressionKeys()
                            .isEmpty());
        }
    }

    private static JsonNode report(
            boolean finding, boolean truncated, int threshold, boolean inspected) {
        return JSON.readTree(
                """
                {"schemaVersion":1,"startUrl":"https://example.test/","findings":[%s],"coverage":{"urls":[]},
                  "architecture":{"seeds":["https://example.test/"],"depthThreshold":%d,"truncated":%s,
                    "pages":[{"url":"https://example.test/","inspected":%s}],
                    "edges":[{"source":"https://example.test/","target":"https://example.test/guide",
                     "emptyOccurrences":%d}]}}
                """
                        .formatted(
                                finding ? FINDING : "",
                                threshold,
                                truncated,
                                inspected,
                                finding ? 1 : 0));
    }
}
