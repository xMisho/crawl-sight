package com.crawlsight.api;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

class ArchitectureResourceTest {
    private static final String GRAPH =
            """
            {"architecture":{"edges":[{"source":"a","target":"b","occurrences":1},
            {"source":"a","target":"c","occurrences":5},{"source":"c","target":"c","occurrences":3}],
            "truncated":true,"incomplete":true}}
            """;

    @Test
    void admitsOnlyTwoInFlightRequestsAndReleasesAfterFailure() throws Exception {
        var admission = new ArchitectureAdmission();
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        assertTrue(admission.preHandle(request, response, this));
        assertTrue(admission.preHandle(request, response, this));
        var rejected = new MockHttpServletResponse();
        assertFalse(admission.preHandle(request, rejected, this));
        assertEquals(429, rejected.getStatus());
        assertEquals("1", rejected.getHeader("Retry-After"));
        assertTrue(rejected.getContentAsString().contains("ARCHITECTURE_BUSY"));
        admission.afterCompletion(request, response, this, new IllegalArgumentException());
        assertTrue(admission.preHandle(request, response, this));
        assertFalse(admission.preHandle(request, new MockHttpServletResponse(), this));
        admission.afterCompletion(request, response, this, null);
        admission.afterCompletion(request, response, this, null);
    }

    @Test
    void filtersBeforeSortingAndPagingAndIsolatesDifferentReports() {
        var bytes = GRAPH.getBytes(StandardCharsets.UTF_8);
        var top = ArchitectureResource.page(bytes, 0, 1, "outgoing", "a", "occurrences");
        assertEquals(2, top.total());
        assertTrue(top.hasMore());
        assertTrue(top.truncated());
        assertEquals("c", top.items().getFirst().path("target").asString());
        assertEquals(1, ArchitectureResource.page(bytes.clone(), 0, 8, "incoming", "c").total());
        assertEquals(
                "b",
                ArchitectureResource.page(bytes, 1, 1, "outgoing", "a", "occurrences")
                        .items()
                        .getFirst()
                        .path("target")
                        .asString());
        assertThrows(
                ResponseStatusException.class,
                () -> ArchitectureResource.page(bytes, 0, 8, "edges", null, "bad"));
        assertThrows(
                ResponseStatusException.class,
                () ->
                        ArchitectureResource.page(
                                "{}".getBytes(StandardCharsets.UTF_8), 0, 8, "edges", null));
    }

    @Test
    void pagesDenseReportWithoutRetainingCoverage() {
        var json = JsonMapper.builder().build();
        var coverage = json.createArrayNode();
        var edges = json.createArrayNode();
        String prefix = "https://example.org/products/category/product-";
        for (int i = 0; i < 1000; i++) {
            var page =
                    coverage.addObject()
                            .put("url", prefix + i)
                            .put("state", "FETCHED")
                            .put("statusCode", 200);
            var links = page.putObject("html").putArray("internalLinks");
            for (int j = 0; j < 128; j++) {
                links.add(prefix + j);
                if (edges.size() < 4000) {
                    edges.addObject()
                            .put("source", prefix + i)
                            .put("target", prefix + j)
                            .put("occurrences", 1);
                }
            }
        }
        var root = json.createObjectNode();
        root.putObject("coverage").set("urls", coverage);
        root.putObject("architecture").set("edges", edges);
        byte[] report = json.writeValueAsBytes(root);
        assertTrue(report.length < 8 * 1024 * 1024);
        for (int i = 0; i < 3; i++) ArchitectureResource.page(report, i, 8, "edges", null);
        long start = System.nanoTime();
        for (int i = 0; i < 10; i++)
            assertEquals(4000, json.readTree(report).path("architecture").path("edges").size());
        long mid = System.nanoTime();
        for (int i = 0; i < 10; i++)
            assertEquals(4000, ArchitectureResource.page(report, i, 8, "edges", null).total());
        System.out.printf(
                "Graph sample %d bytes, 10 full reads %.1f ms, 10 warm pages %.1f ms%n",
                report.length, (mid - start) / 1e6, (System.nanoTime() - mid) / 1e6);
    }
}
