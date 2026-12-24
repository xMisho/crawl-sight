package com.crawlsight.crawler;

import static org.junit.jupiter.api.Assertions.*;

import com.crawlsight.inspection.HtmlPageParser;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

class LinkArchitectureTest {
    private static final URI ROOT = URI.create("https://example.test/");
    private final HtmlPageParser parser = new HtmlPageParser();

    @Test
    void countsOccurrencesSeparatelyAndComputesDepthOnlyFromSeeds() throws Exception {
        var a = ROOT.resolve("a");
        var b = ROOT.resolve("b");
        var c = ROOT.resolve("c");
        var disconnected = ROOT.resolve("sitemap-only");
        var entries =
                List.of(
                        entry(
                                ROOT,
                                """
                                <a href="/a">First</a><a href="/a"><img alt="Second"></a>
                                <a href="/a"><img alt=""></a><a href="/b">B</a>
                                """),
                        entry(a, "<a href='/a'>Self</a><a href='/b'>B</a>"),
                        entry(b, "<a href='/c' aria-label='Read C'></a>"),
                        entry(disconnected, "<a href='/c'>C</a>"));
        var graph =
                LinkArchitecture.build(
                        entries, List.of(ROOT), CrawlScope.DEFAULT.rules(ROOT), null, false, 1);

        var link =
                graph.edges().stream()
                        .filter(e -> e.source().equals(ROOT) && e.target().equals(a))
                        .findFirst()
                        .orElseThrow();
        assertEquals(3, link.occurrences());
        assertEquals(1, link.emptyOccurrences());
        assertEquals("Second", link.anchors().get(1).accessibleName());
        assertEquals(1, page(graph, a).incomingPages());
        assertEquals(3, page(graph, a).incomingOccurrences());
        assertEquals(2, page(graph, c).depth());
        assertEquals(2, page(graph, c).incomingPages());
        assertFalse(page(graph, c).inspected());
        assertNull(page(graph, disconnected).depth());
        assertEquals(2, graph.depthDistribution().get(1));
    }

    @Test
    void marksDensePagesAsTruncated() throws Exception {
        var html = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            html.append("<a href='/").append(i).append("'>Page</a>");
        }
        var graph =
                LinkArchitecture.build(
                        List.of(entry(ROOT, html.toString())),
                        List.of(ROOT),
                        CrawlScope.DEFAULT.rules(ROOT),
                        null,
                        false,
                        3);
        assertEquals(128, graph.edges().size());
        assertTrue(graph.truncated());
        assertTrue(graph.incomplete());
    }

    private SiteCrawler.CrawlEntry entry(URI url, String html) throws Exception {
        return new SiteCrawler.CrawlEntry(
                url,
                parser.parse(url, 200, "text/html", html.getBytes(StandardCharsets.UTF_8)),
                null);
    }

    private LinkArchitecture.Page page(LinkArchitecture graph, URI url) {
        return graph.pages().stream().filter(p -> p.url().equals(url)).findFirst().orElseThrow();
    }
}
