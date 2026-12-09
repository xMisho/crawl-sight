package com.crawlsight;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SiteCrawlerTest {
    @Test
    void visitsEachUrlOnceInBreadthFirstOrderAndReports404() throws Exception {
        try (TestSite site = new TestSite()) {
            var result = new SiteCrawler(new PageInspector()).crawl(site.root.resolve("#top"), 10);

            assertEquals(List.of("/", "/a", "/b", "/missing"), List.copyOf(site.requests));
            assertEquals(List.of(200, 200, 200, 404),
                    result.entries().stream().map(entry -> entry.page().statusCode()).toList());
            assertEquals(0, result.remainingUrls());
        }
    }

    @Test
    void stopsAtPageLimitAndCountsPendingUrls() throws Exception {
        try (TestSite site = new TestSite()) {
            var result = new SiteCrawler(new PageInspector()).crawl(site.root, 2);

            assertEquals(List.of("/", "/a"), List.copyOf(site.requests));
            assertEquals(2, result.entries().size());
            assertEquals(2, result.remainingUrls());
        }
    }

    @Test
    void recordsFetchFailureAndContinuesWithPendingUrls() throws Exception {
        try (TestSite site = new TestSite()) {
            PageInspector inspector = new PageInspector() {
                @Override
                public PageInspection inspect(URI url) throws IOException, InterruptedException {
                    if (url.getPath().equals("/a")) {
                        throw new IOException("Test connection failure");
                    }
                    return super.inspect(url);
                }
            };
            var result = new SiteCrawler(inspector).crawl(site.root, 3);

            assertEquals(List.of("/", "/b"), List.copyOf(site.requests));
            assertEquals("Test connection failure", result.entries().get(1).fetchError());
            assertEquals(200, result.entries().get(2).page().statusCode());
            assertEquals(1, result.remainingUrls());
        }
    }

    @Test
    void rejectsZeroPageLimit() {
        var crawler = new SiteCrawler(new PageInspector());
        assertThrows(IllegalArgumentException.class, () -> crawler.crawl(URI.create("http://localhost/"), 0));
    }

    private static class TestSite implements AutoCloseable {
        private final ConcurrentLinkedQueue<String> requests = new ConcurrentLinkedQueue<>();
        private final HttpServer server;
        private final URI root;

        TestSite() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            root = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            addPage("/", 200, "<a href='/a'>A</a><a href='/b'>B</a>");
            addPage("/a", 200, "<a href='/missing#first'>Missing</a><a href='/'>Home</a>");
            addPage("/b", 200, "<a href='/missing#second'>Missing again</a>");
            addPage("/missing", 404, "<a href='/ignored'>Ignored error-page link</a>");
            server.start();
        }

        private void addPage(String path, int status, String html) {
            server.createContext(path, exchange -> {
                try (exchange) {
                    requests.add(exchange.getRequestURI().getPath());
                    byte[] body = html.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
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
