package com.crawlsight.crawler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crawlsight.analysis.BrokenLinks;
import com.crawlsight.analysis.SeoAuditEngine;
import com.crawlsight.http.HttpFetcher;
import com.crawlsight.inspection.HtmlPageParser;
import com.crawlsight.inspection.PageInspector;
import com.crawlsight.model.PageInspection;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class SiteCrawlerTest {
    private final HttpFetcher fetcher = new HttpFetcher();

    private static final Duration TEST_DELAY = Duration.ofMillis(1);

    @Test
    void unicodeLinksShareOneRequest() throws Exception {
        try (var site = new TestSite()) {
            site.server.removeContext("/");
            site.addPage("/", 200, "<a href='/café'>A</a><a href='/caf%C3%A9'>B</a>");
            site.addPage("/café", 404, "missing");
            new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher)
                    .crawl(site.root, 10, TEST_DELAY);
            assertEquals(List.of("/robots.txt", "/", "/café"), List.copyOf(site.requests));
        }
    }

    @Test
    void emptySegmentsSurviveCrawling() throws Exception {
        try (var site = new TestSite()) {
            site.server.removeContext("/");
            site.addPage(
                    "/", 200, "<a href='/x/y'>A</a><a href='/x//y'>B</a><a href='/x/y/'>C</a>");
            site.addPage("/x/y", 200, "ok");
            site.addPage("/x//y", 404, "missing");
            new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher)
                    .crawl(site.root, 10, TEST_DELAY);
            assertEquals(
                    List.of("/robots.txt", "/", "/x/y", "/x//y", "/x/y/"),
                    List.copyOf(site.requests));
            assertEquals(
                    site.root + "x//y/%2F",
                    CrawlUrls.normalize(URI.create(site.root + "x//z/../y/%2F")).toString());
        }
    }

    @Test
    void redirectReferencesKeepPathAndQuery() throws Exception {
        try (var site = new TestSite()) {
            var inspector = new PageInspector(fetcher, new HtmlPageParser());
            for (String ref :
                    List.of(
                            "?lang=fr",
                            "?id=2",
                            "?",
                            "#fragment",
                            "../destination",
                            "/destination",
                            "next//item")) {
                site.redirect("/dir/page", 302, ref);
                var actual =
                        inspector.inspect(site.root.resolve("dir/page?old")).redirectLocation();
                String expected =
                        ref.startsWith("?")
                                ? "dir/page" + ref
                                : ref.startsWith("#")
                                        ? "dir/page?old" + ref
                                        : ref.startsWith("next") ? "dir/next//item" : "destination";
                assertEquals(site.root + expected, actual.resolvedUrl().toString());
                site.server.removeContext("/dir/page");
            }
        }
    }

    @Test
    void followsFivePacedRobotsRedirectsAndAppliesFinalRules() throws Exception {
        try (var site = new TestSite();
                var session = fetcher.openSession(site.root, TEST_DELAY)) {
            site.server.removeContext("/robots.txt");
            site.redirect("/robots.txt", 301, "first");
            site.redirect("/first", 302, "/second");
            site.redirect("/second", 303, site.root.resolve("third").toString());
            site.redirect("/third", 307, "fourth#fragment");
            site.redirect("/fourth", 308, "/final");
            site.addResponse(
                    "/final",
                    200,
                    "User-agent: CrawlSight\nDisallow: /private\nSitemap: "
                            + site.root.resolve("map.xml"),
                    "text/plain");
            var policy = RobotsPolicy.load(site.root, session);
            assertTrue(policy.allows(site.root));
            assertFalse(policy.allows(site.root.resolve("private")));
            assertEquals(List.of(site.root.resolve("map.xml").toString()), policy.sitemaps());
            assertEquals(6, site.requests.size());
            site.server.removeContext("/final");
            site.redirect("/final", 302, "/sixth");
            assertEquals(
                    "robots.txt redirect limit exceeded",
                    RobotsPolicy.load(site.root, session).error());
            assertFalse(site.requests.contains("/sixth"));
        }
    }

    @Test
    void rejectsUnsafeOrInvalidRobotsRedirectsWithoutFetchingThem() throws Exception {
        try (var site = new TestSite();
                var session = fetcher.openSession(site.root, TEST_DELAY)) {
            for (String target :
                    List.of(
                            "/robots.txt#loop",
                            "https://127.0.0.1/",
                            "//localhost:9000/path",
                            "http://user@" + site.root.getRawAuthority() + "/",
                            "file:///tmp/example",
                            "http://[",
                            "")) {
                site.server.removeContext("/robots.txt");
                site.redirect("/robots.txt", 302, target);
                site.requests.clear();
                var result = RobotsPolicy.load(site.root, session);
                assertFalse(result.allows(site.root), target);
                assertTrue(result.error() != null);
                assertEquals(List.of("/robots.txt"), List.copyOf(site.requests));
            }
        }
    }

    @Test
    void allowsMissingPoliciesButStopsOnDenialRateLimitsAndServerErrors() throws Exception {
        for (int status : List.of(204, 404, 410, 401, 403, 429, 500, 503, 206, 304)) {
            try (var site = new TestSite(status, "");
                    var session = fetcher.openSession(site.root, TEST_DELAY)) {
                assertEquals(
                        List.of(204, 404, 410).contains(status),
                        RobotsPolicy.load(site.root, session).allows(site.root),
                        "HTTP " + status);
            }
        }
    }

    @Test
    void ignoresCloudflareEmailPlaceholdersInCrawlAndArchitecture() throws Exception {
        try (var site = new TestSite()) {
            site.server.removeContext("/");
            site.addPage(
                    "/",
                    200,
                    """
                    <a href="/cdn-cgi/l/email-protection#abcdef">Email</a>
                    <a href="/cdn-cgi/l/email-protection?x=1">Email</a>
                    <a href="/cdn-cgi/l/email-protection-guide">Guide</a>
                    <a href="/missing">Real broken link</a>
                    """);
            site.addPage("/cdn-cgi/l/email-protection-guide", 200, "Guide");
            var result =
                    new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher)
                            .crawl(site.root, 10, TEST_DELAY);
            assertEquals(
                    List.of("/robots.txt", "/", "/cdn-cgi/l/email-protection-guide", "/missing"),
                    List.copyOf(site.requests));
            assertEquals(2, result.entries().getFirst().page().linkObservations().links().size());
            assertEquals(
                    List.of(new BrokenLinks.Finding(site.root, site.root.resolve("missing"), 404)),
                    new SeoAuditEngine(List.of(new BrokenLinks())).audit(result));
        }
    }

    @Test
    void visitsEachUrlOnceInBreadthFirstOrderAndReports404() throws Exception {
        try (TestSite site = new TestSite()) {
            var result =
                    new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher)
                            .crawl(site.root.resolve("#top"), 10, TEST_DELAY);

            assertEquals(
                    List.of("/robots.txt", "/", "/a", "/b", "/missing"),
                    List.copyOf(site.requests));
            assertEquals(
                    List.of(200, 200, 200, 404),
                    result.entries().stream().map(entry -> entry.page().statusCode()).toList());
            assertEquals(0, result.remainingUrls());
            assertEquals(
                    List.of(
                            new BrokenLinks.Finding(
                                    site.root.resolve("/a"), site.root.resolve("/missing"), 404),
                            new BrokenLinks.Finding(
                                    site.root.resolve("/b"), site.root.resolve("/missing"), 404)),
                    new SeoAuditEngine(List.of(new BrokenLinks())).audit(result));
        }
    }

    @Test
    void stopsAtPageLimitAndCountsPendingUrls() throws Exception {
        try (TestSite site = new TestSite()) {
            var result =
                    new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher)
                            .crawl(site.root, 2, TEST_DELAY);

            assertEquals(List.of("/robots.txt", "/", "/a"), List.copyOf(site.requests));
            assertEquals(2, result.entries().size());
            assertEquals(2, result.remainingUrls());
            assertEquals(
                    List.of(site.root.resolve("/b"), site.root.resolve("/missing")),
                    result.unvisitedUrls());
            assertTrue(new SeoAuditEngine(List.of(new BrokenLinks())).audit(result).isEmpty());
        }
    }

    @Test
    void recordsFetchFailureAndContinuesWithPendingUrls() throws Exception {
        try (TestSite site = new TestSite()) {
            PageInspector inspector =
                    new PageInspector(fetcher, new HtmlPageParser()) {
                        @Override
                        public PageInspection inspect(URI url, HttpFetcher.RequestSession requests)
                                throws IOException, InterruptedException {
                            if (url.getPath().equals("/a")) {
                                throw new IOException("Test connection failure");
                            }
                            return super.inspect(url, requests);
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
        assertThrows(
                IllegalArgumentException.class,
                () -> crawler.crawl(URI.create("http://localhost/"), 0));
    }

    @Test
    void appliesNamedRobotsRulesAndSpacesAllowedRequests() throws Exception {
        String robots =
                """
                User-agent: *
                Disallow: /

                User-agent: CrawlSight
                Disallow: /a
                Disallow: /missing*
                Allow: /b$
                """;
        try (TestSite site = new TestSite(200, robots)) {
            Duration delay = Duration.ofMillis(75);
            var result =
                    new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher)
                            .crawl(site.root, 2, delay);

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
            var result =
                    new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher)
                            .crawl(site.root, 10, TEST_DELAY);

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
            site.server.createContext(
                    "/a",
                    exchange -> {
                        try (exchange) {
                            exchange.getResponseHeaders().set("Content-Type", "text/html");
                            exchange.sendResponseHeaders(200, 0);
                            exchange.getResponseBody()
                                    .write(new byte[PageInspector.PAGE_BODY_LIMIT_BYTES + 1]);
                        }
                    });
            var result =
                    new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher)
                            .crawl(site.root, 3, TEST_DELAY);

            assertTrue(result.entries().get(1).fetchError().contains("exceeds 2097152 bytes"));
            assertEquals(200, result.entries().get(2).page().statusCode());
        }
    }

    @Test
    void rejectsOversizedRobotsPolicyBeforeFetchingPages() throws Exception {
        try (TestSite site = new TestSite(200, "#".repeat(512 * 1024 + 1))) {
            var result =
                    new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher)
                            .crawl(site.root, 3, TEST_DELAY);

            assertEquals(List.of("/robots.txt"), List.copyOf(site.requests));
            assertTrue(result.entries().isEmpty());
            assertTrue(result.robotsError().contains("exceeds 524288 bytes"));
        }
    }

    @Test
    void boundsTotalDiscoveryIndependentlyOfFetchAttempts() throws Exception {
        try (TestSite site = new TestSite()) {
            var crawler =
                    new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher);
            var result = crawler.crawl(site.root, 10, TEST_DELAY, 2, 10);

            assertEquals(List.of("/robots.txt", "/", "/a"), List.copyOf(site.requests));
            assertEquals(2, result.discoveredUrls());
            assertTrue(result.discoveryTruncated());
            assertFalse(result.queueTruncated());
            assertEquals(0, result.remainingUrls());
        }
    }

    @Test
    void boundsPendingQueueButContinuesDiscoveringAfterItDrains() throws Exception {
        try (TestSite site = new TestSite()) {
            var crawler =
                    new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher);
            var result = crawler.crawl(site.root, 10, TEST_DELAY, 10, 1);

            assertEquals(List.of("/robots.txt", "/", "/a", "/missing"), List.copyOf(site.requests));
            assertEquals(3, result.discoveredUrls());
            assertFalse(result.discoveryTruncated());
            assertTrue(result.queueTruncated());
        }
    }

    @Test
    void simultaneousCrawlsShareHttpPacingIncludingRobotsRequests() throws Exception {
        try (TestSite site = new TestSite();
                var workers = Executors.newFixedThreadPool(2)) {
            Duration delay = Duration.ofMillis(60);
            var crawler =
                    new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher);
            var start = new CountDownLatch(1);
            var a =
                    workers.submit(
                            () -> {
                                start.await();
                                return crawler.crawl(site.root, 2, delay);
                            });
            var b =
                    workers.submit(
                            () -> {
                                start.await();
                                return crawler.crawl(site.root, 2, delay);
                            });
            start.countDown();

            assertEquals(2, a.get(5, TimeUnit.SECONDS).entries().size());
            assertEquals(2, b.get(5, TimeUnit.SECONDS).entries().size());
            assertEquals(2L, site.requests.stream().filter("/robots.txt"::equals).count());
            var times = List.copyOf(site.requestTimes);
            assertEquals(6, times.size());
            for (int i = 1; i < times.size(); i++) {
                assertTrue(times.get(i) - times.get(i - 1) >= delay.toNanos());
            }
        }
    }

    @Test
    void sharesCooldownAcrossSequentialCrawlsAndStandaloneInspection() throws Exception {
        try (TestSite site = new TestSite()) {
            Duration delay = Duration.ofMillis(150);
            var inspector = new PageInspector(fetcher, new HtmlPageParser());
            var crawler = new SiteCrawler(inspector, fetcher);

            assertEquals(1, crawler.crawl(site.root, 1, delay).entries().size());
            assertEquals(1, crawler.crawl(site.root, 1, delay).entries().size());
            assertEquals(200, inspector.inspect(site.root.resolve("/a")).statusCode());
            assertEquals(1, crawler.crawl(site.root, 1, delay).entries().size());

            assertEquals(
                    List.of("/robots.txt", "/", "/robots.txt", "/", "/a", "/robots.txt", "/"),
                    List.copyOf(site.requests));
            var times = List.copyOf(site.requestTimes);
            assertTrue(
                    times.get(2) - times.get(1) >= delay.toNanos(),
                    "The second robots.txt request must wait for the first crawl's cooldown");
            assertTrue(
                    times.get(4) - times.get(3) >= delay.toNanos(),
                    "A standalone inspection must wait for the preceding crawl");
            assertTrue(
                    times.get(5) - times.get(4) >= HttpFetcher.DEFAULT_DELAY.toNanos(),
                    "A subsequent crawl must wait for a standalone inspection's cooldown");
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

        private void redirect(String path, int status, String location) {
            server.createContext(
                    path,
                    exchange -> {
                        try (exchange) {
                            requests.add(exchange.getRequestURI().getPath());
                            if (!location.isEmpty())
                                exchange.getResponseHeaders().set("Location", location);
                            exchange.sendResponseHeaders(status, -1);
                        }
                    });
        }

        private void addPage(String path, int status, String html) {
            addResponse(path, status, html, "text/html; charset=UTF-8");
        }

        private void addResponse(String path, int status, String content, String contentType) {
            server.createContext(
                    path,
                    exchange -> {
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
