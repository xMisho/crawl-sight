package com.crawlsight.api.jobs;

import com.crawlsight.CrawlSightApplication;
import com.sun.net.httpserver.HttpServer;

import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class BrowserCrawlFixture {
    private static final URI SITE =
            URI.create("http://127.0.0.1:" + Integer.getInteger("fixture.site.port", 8769) + "/");

    private BrowserCrawlFixture() {}

    public static void main(String[] args) throws Exception {
        String title = Boolean.getBoolean("fixture.fixed") ? "<title>Fixture</title>" : "";
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", SITE.getPort()), 0);
        server.createContext(
                "/",
                exchange -> {
                    try (exchange) {
                        boolean robots = "/robots.txt".equals(exchange.getRequestURI().getPath());
                        String path = exchange.getRequestURI().getPath();
                        if (path.startsWith("/catalog/")) {
                            catalog(exchange, path);
                            return;
                        }
                        // Exercise the packaged serializer with real HTTP responses below the
                        // per-page limit.
                        String dense =
                                path.startsWith("/dense/")
                                        ? "<html><body><h1>"
                                                + "x".repeat(480_000)
                                                + "</h1><a href='/dense/"
                                                + (Integer.parseInt(path.substring(7)) + 1)
                                                + "'>Next</a></body></html>"
                                        : null;
                        byte[] body =
                                (dense != null
                                                ? dense
                                                : robots
                                                        ? "User-agent: *\nDisallow: /private"
                                                        : ("<html><head>"
                                                                + title
                                                                + "</head><body><a"
                                                                + " href='/private'>Private</a><h1>Fixture</h1></body></html>"))
                                        .getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders()
                                .set("Content-Type", robots ? "text/plain" : "text/html");
                        exchange.sendResponseHeaders(200, body.length);
                        exchange.getResponseBody().write(body);
                    }
                });
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
        try {
            var settings =
                    new ArrayList<>(
                            List.of(
                                    "--server.address=127.0.0.1",
                                    "--server.port=" + Integer.getInteger("fixture.api.port", 8770),
                                    "--logging.level.root=ERROR",
                                    "--spring.web.resources.add-mappings=false"));
            if (Boolean.getBoolean("fixture.postgres")) {
                settings.addAll(
                        List.of(
                                "--spring.autoconfigure.exclude=",
                                "--crawlsight.postgres=true",
                                "--spring.jpa.hibernate.ddl-auto=validate",
                                "--spring.jpa.open-in-view=false"));
            }
            new SpringApplicationBuilder(CrawlSightApplication.class, FixtureConfiguration.class)
                    .web(WebApplicationType.SERVLET)
                    .bannerMode(Banner.Mode.OFF)
                    .run(settings.toArray(String[]::new));
        } catch (RuntimeException exception) {
            server.stop(0);
            throw exception;
        }
    }

    // Test-only storefront with category pages, product variants and deliberately mixed SEO
    // signals.
    private static void catalog(com.sun.net.httpserver.HttpExchange exchange, String path)
            throws java.io.IOException {
        int status =
                switch (path) {
                    case "/catalog/retired" -> 404;
                    case "/catalog/outage" -> 503;
                    case "/catalog/legacy", "/catalog/moved" -> 301;
                    default -> 200;
                };
        if (status == 301)
            exchange.getResponseHeaders()
                    .set(
                            "Location",
                            path.endsWith("legacy") ? "/catalog/moved" : "/catalog/item-1");
        var html = new StringBuilder("<html");
        if (path.startsWith("/catalog/item-")) {
            int id = Integer.parseInt(path.substring(14));
            int variant = id % 30;
            String title =
                    switch (variant) {
                        case 0 -> "";
                        case 1 -> "<title>Bag</title>";
                        case 2 -> "<title>" + "Leather travel bag ".repeat(6) + "</title>";
                        case 3 -> "<title>Travel bags and accessories</title><title>Travel</title>";
                        default -> "<title>Canvas day pack, edition " + id + "</title>";
                    };
            html.append(variant == 4 ? ">" : variant == 5 ? " lang='??'>" : " lang='en'>")
                    .append("<head>")
                    .append(title);
            if (variant != 6)
                html.append("<meta name='description' content='")
                        .append(variant == 7 ? "Travel gear ".repeat(22) : "Day packs and bags")
                        .append("'>");
            if (variant == 8) html.append("<meta name='description' content='Bags'>");
            if (variant == 9) html.append("<meta name='robots' content='index,noindex'>");
            if (variant == 10) html.append("<meta name='robots' content='noindex'>");
            if (variant == 11)
                html.append("<link rel='alternate' hreflang='??' href='/catalog/item-2'>");
            if (variant == 12)
                html.append("<link rel='alternate' hreflang='fr' href='/catalog/item-2'>");
            if (variant == 13) html.append("<link rel='canonical' href='/catalog/item-2'>");
            if (variant != 14)
                html.append("<link rel='canonical' href='")
                        .append(
                                switch (variant) {
                                    case 15 -> "/catalog/retired";
                                    case 16 -> "/catalog/legacy";
                                    case 17 -> "/catalog/item-10";
                                    default -> path;
                                })
                        .append("'>");
            html.append("</head><body>");
            if (variant != 18) html.append("<h1>Canvas day pack</h1>");
            if (variant == 19) html.append("<h1>Accessories</h1>");
            html.append(
                            "<img src='/images/bag.jpg'><p>Lightweight recycled canvas pack with"
                                    + " adjustable straps. Edition ")
                    .append(id)
                    .append("</p><a href='/catalog/'>All categories</a>");
            if (variant == 20) html.append("<a href='/catalog/item-1'></a>");
        } else {
            html.append(
                    " lang='en'><head><title>Travel gear collections</title></head><body><h1>Travel"
                            + " gear</h1>");
            if (path.equals("/catalog/")) {
                for (int i = 0; i < 10; i++)
                    html.append("<a href='/catalog/group-")
                            .append(i)
                            .append("'>Collection ")
                            .append(i)
                            .append("</a>");
                html.append(
                        "<a href='/catalog/retired'>Retired</a><a"
                                + " href='/catalog/outage'>Stock</a><a"
                                + " href='/catalog/legacy'>Archive</a>");
            } else if (path.startsWith("/catalog/group-")) {
                int group = Integer.parseInt(path.substring(15));
                for (int i = 1; i <= 30; i++)
                    html.append("<a href='/catalog/item-")
                            .append(group * 30 + i)
                            .append("'>Pack ")
                            .append(i)
                            .append("</a>");
            }
        }
        byte[] bytes = html.append("</body></html>").toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Configuration(proxyBeanMethods = false)
    static class FixtureConfiguration {
        @Bean
        DestinationPolicy browserFixtureDestinations() {
            return new DestinationPolicy(host -> List.of(), SITE);
        }
    }
}
