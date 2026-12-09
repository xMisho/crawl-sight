package com.crawlsight;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SiteCrawlerTest {
    private final HttpFetcher fetcher = new HttpFetcher();

    private static final Duration TEST_DELAY = Duration.ofMillis(1);

    @Test
    void visitsEachUrlOnceInBreadthFirstOrderAndReports404() throws Exception {
        try (TestSite site = new TestSite()) {
            var result = new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher).crawl(site.root.resolve("#top"), 10, TEST_DELAY);

            assertEquals(List.of("/robots.txt", "/", "/a", "/b", "/missing"), List.copyOf(site.requests));
            assertEquals(List.of(200, 200, 200, 404),
                    result.entries().stream().map(entry -> entry.page().statusCode()).toList());
            assertEquals(0, result.remainingUrls());
            assertEquals(List.of(
                    new BrokenLinks.Finding(site.root.resolve("/a"), site.root.resolve("/missing"), 404),
                    new BrokenLinks.Finding(site.root.resolve("/b"), site.root.resolve("/missing"), 404)
            ), BrokenLinks.analyze(result));
        }
    }

    @Test
    void stopsAtPageLimitAndCountsPendingUrls() throws Exception {
        try (TestSite site = new TestSite()) {
            var result = new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher).crawl(site.root, 2, TEST_DELAY);

            assertEquals(List.of("/robots.txt", "/", "/a"), List.copyOf(site.requests));
            assertEquals(2, result.entries().size());
            assertEquals(2, result.remainingUrls());
            assertTrue(BrokenLinks.analyze(result).isEmpty());
        }
    }

    @Test
    void recordsFetchFailureAndContinuesWithPendingUrls() throws Exception {
        try (TestSite site = new TestSite()) {
            PageInspector inspector = new PageInspector(fetcher, new HtmlPageParser()) {
                @Override
                public PageInspection inspect(URI url) throws IOException, InterruptedException {
                    if (url.getPath().equals("/a")) {
                        throw new IOException("Test connection failure");
                    }
                    return super.inspect(url);
                }
            };
            var result = new SiteCrawler(inspector, fetcher).crawl(site.root, 3, TEST_DELAY);

            assertEquals(List.of("/robots.txt", "/", "/b"), List.copyOf(site.requests));
            assertEquals("Test connection failure", result.entries().get(1).fetchError());
            assertEquals(200, result.entries().get(2).page().statusCode());
            assertEquals(1, result.remainingUrls());
        }
    }

    @Test
    void rejectsZeroPageLimit() {
        var crawler = new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher);
        assertThrows(IllegalArgumentException.class, () -> crawler.crawl(URI.create("http://localhost/"), 0));
    }

    @Test
    void appliesNamedRobotsRulesAndSpacesAllowedRequests() throws Exception {
        String robots = """
                User-agent: *
                Disallow: /

                User-agent: CrawlSight
                Disallow: /a
                Disallow: /missing*
                Allow: /b$
                """;
        try (TestSite site = new TestSite(200, robots)) {
            Duration delay = Duration.ofMillis(75);
            var result = new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher).crawl(site.root, 2, delay);

            assertEquals(List.of("/robots.txt", "/", "/b"), List.copyOf(site.requests));
            assertEquals(List.of(site.root.resolve("/a")), result.robotsSkipped());
            assertEquals(1, result.remainingUrls());
            var times = List.copyOf(site.requestTimes);
            for (int i = 1; i < times.size(); i++) {
                assertTrue(times.get(i) - times.get(i - 1) >= delay.toNanos());
            }
        }
    }

    @Test
    void blocksPageRequestsWhenRobotsPolicyCannotBeRetrieved() throws Exception {
        try (TestSite site = new TestSite(503, "")) {
            var result = new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher).crawl(site.root, 10, TEST_DELAY);

            assertEquals(List.of("/robots.txt"), List.copyOf(site.requests));
            assertEquals(List.of(), result.entries());
            assertEquals(List.of(site.root), result.robotsSkipped());
            assertEquals("HTTP 503", result.robotsError());
        }
    }

    @Test
    void rejectsOversizedChunkedPageAndContinuesCrawl() throws Exception {
        try (TestSite site = new TestSite()) {
            site.server.removeContext("/a");
            site.server.createContext("/a", exchange -> {
                try (exchange) {
                    exchange.getResponseHeaders().set("Content-Type", "text/html");
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().write(new byte[PageInspector.PAGE_BODY_LIMIT_BYTES + 1]);
                }
            });
            var result = new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher).crawl(site.root, 3, TEST_DELAY);

            assertTrue(result.entries().get(1).fetchError().contains("exceeds 2097152 bytes"));
            assertEquals(200, result.entries().get(2).page().statusCode());
        }
    }

    @Test
    void rejectsOversizedRobotsPolicyBeforeFetchingPages() throws Exception {
        try (TestSite site = new TestSite(200, "#".repeat(512 * 1024 + 1))) {
            var result = new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher).crawl(site.root, 3, TEST_DELAY);

            assertEquals(List.of("/robots.txt"), List.copyOf(site.requests));
            assertTrue(result.entries().isEmpty());
            assertTrue(result.robotsError().contains("exceeds 524288 bytes"));
        }
    }

    private static class TestSite implements AutoCloseable {
        private final ConcurrentLinkedQueue<String> requests = new ConcurrentLinkedQueue<>();
        private final ConcurrentLinkedQueue<Long> requestTimes = new ConcurrentLinkedQueue<>();
        private final HttpServer server;
        private final URI root;

        TestSite() throws IOException {
            this(404, "");
        }

        TestSite(int robotsStatus, String robots) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            root = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            addResponse("/robots.txt", robotsStatus, robots, "text/plain; charset=UTF-8");
            addPage("/", 200, "<a href='/a'>A</a><a href='/b'>B</a>");
            addPage("/a", 200, "<a href='/missing#first'>Missing</a><a href='/'>Home</a>");
            addPage("/b", 200, "<a href='/missing#second'>Missing again</a>");
            addPage("/missing", 404, "<a href='/ignored'>Ignored error-page link</a>");
            server.start();
        }

        private void addPage(String path, int status, String html) {
            addResponse(path, status, html, "text/html; charset=UTF-8");
        }

        private void addResponse(String path, int status, String content, String contentType) {
            server.createContext(path, exchange -> {
                try (exchange) {
                    requests.add(exchange.getRequestURI().getPath());
                    requestTimes.add(System.nanoTime());
                    byte[] body = content.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", contentType);
                    exchange.sendResponseHeaders(status, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
