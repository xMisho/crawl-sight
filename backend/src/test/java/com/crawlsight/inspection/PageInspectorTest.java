package com.crawlsight.inspection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.crawlsight.http.HttpFetcher;
import com.crawlsight.model.PageInspection;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

class PageInspectorTest {
    private final HttpFetcher fetcher = new HttpFetcher();

    @Test
    void stripsEmbeddedHtmlWhitespaceBeforeResolvingLinks() throws Exception {
        URI base = URI.create("https://example.test/dir/page");
        for (String separator : List.of("&#9;", "&#13;", "&#10;", "\t", "\r", "\n")) {
            String href = "a" + separator + "/b";
            String html =
                    "<link rel=canonical href='"
                            + href
                            + "'>"
                            + "<link rel=alternate hreflang=fr href='"
                            + href
                            + "'>"
                            + "<a href='"
                            + href
                            + "'>Read</a>";
            var page =
                    new HtmlPageParser()
                            .parse(base, 200, "text/html", html.getBytes(StandardCharsets.UTF_8));
            URI expected = base.resolve("a/b");
            assertEquals(List.of(expected.toString()), page.internalLinks());
            assertEquals(expected, page.canonicalDeclarations().getFirst().resolvedUrl());
            assertEquals(expected, page.hreflang().getFirst().target());
        }
    }

    @Test
    void readsHtmlMetadataAndKeepsUniqueSameOriginLinks() throws Exception {
        String html =
                """
                <!doctype html>
                <html><head>
                  <title>Café CrawlSight</title>
                  <meta name="Description" content="Sample page">
                  <link rel="alternate CANONICAL" href="/canonical">
                </head><body>
                  <h1>Welcome</h1><h2>Details</h2>
                  <a href="../guide#intro">Guide</a>
                  <a href="/guide#details">Guide again</a>
                  <a href="#intro">This section</a>
                  <a href="https://example.org/guide">External guide</a>
                </body></html>
                """;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext(
                    "/nested/page",
                    exchange -> {
                        try (exchange) {
                            byte[] body = html.getBytes(StandardCharsets.ISO_8859_1);
                            exchange.getResponseHeaders()
                                    .set("Content-Type", "text/html; charset=ISO-8859-1");
                            exchange.sendResponseHeaders(200, body.length);
                            exchange.getResponseBody().write(body);
                        }
                    });
            server.start();
            String origin = "http://127.0.0.1:" + server.getAddress().getPort();

            PageInspection page =
                    new PageInspector(fetcher, new HtmlPageParser())
                            .inspect(URI.create(origin + "/nested/page"));

            assertEquals(
                    new PageInspection(
                            200,
                            "Café CrawlSight",
                            "Sample page",
                            List.of(
                                    new PageInspection.Heading("h1", "Welcome"),
                                    new PageInspection.Heading("h2", "Details")),
                            origin + "/canonical",
                            List.of(origin + "/guide"),
                            true,
                            List.of(),
                            List.of(
                                    new PageInspection.UrlDeclaration(
                                            "/canonical", URI.create(origin + "/canonical"))),
                            List.of(),
                            List.of(),
                            List.of(),
                            null,
                            new com.crawlsight.model.ContentMetrics(
                                    1,
                                    1,
                                    15,
                                    11,
                                    9,
                                    "5dfb836ed9e32f241333ccf39fd1b9befe0d970f81e243fcf6a17e2ca5ad3846",
                                    0,
                                    List.of(),
                                    null,
                                    null,
                                    false),
                            new PageInspection.LinkObservations(
                                    List.of(
                                            new PageInspection.InternalLink(
                                                    URI.create(origin + "/guide"),
                                                    2,
                                                    0,
                                                    List.of(
                                                            new PageInspection.Anchor(
                                                                    "Guide", "Guide"),
                                                            new PageInspection.Anchor(
                                                                    "Guide again",
                                                                    "Guide again")))),
                                    false)),
                    page);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void reportsRedirectWithoutFetchingItsDestination() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext(
                    "/redirect",
                    exchange -> {
                        try (exchange) {
                            exchange.getResponseHeaders().set("Location", "/destination");
                            exchange.getResponseHeaders().add("X-Robots-Tag", "noindex");
                            exchange.getResponseHeaders()
                                    .add("X-Robots-Tag", "googlebot: nofollow");
                            exchange.sendResponseHeaders(302, -1);
                        }
                    });
            server.start();
            URI url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/redirect");

            assertEquals(
                    new PageInspection(
                            302,
                            "",
                            "",
                            List.of(),
                            "",
                            List.of(),
                            false,
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of("noindex", "googlebot: nofollow"),
                            new PageInspection.UrlDeclaration(
                                    "/destination", url.resolve("/destination"))),
                    new PageInspector(fetcher, new HtmlPageParser()).inspect(url));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsNonHttpUrls() {
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new PageInspector(fetcher, new HtmlPageParser())
                                .inspect(URI.create("file:///tmp/page.html")));
    }
}
