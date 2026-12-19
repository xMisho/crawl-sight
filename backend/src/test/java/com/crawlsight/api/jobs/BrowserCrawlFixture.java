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
import java.util.List;
import java.util.ArrayList;

public final class BrowserCrawlFixture {
    private static final URI SITE = URI.create("http://127.0.0.1:" + Integer.getInteger("fixture.site.port", 8769) + "/");

    private BrowserCrawlFixture() {}

    public static void main(String[] args) throws Exception {
        String title = Boolean.getBoolean("fixture.fixed") ? "<title>Fixture</title>" : "";
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", SITE.getPort()), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                boolean robots = "/robots.txt".equals(exchange.getRequestURI().getPath());
                String path = exchange.getRequestURI().getPath();
                // Exercise the packaged serializer with real HTTP responses below the per-page limit.
                String dense = path.startsWith("/dense/") ? "<html><body><h1>" + "x".repeat(480_000)
                        + "</h1><a href='/dense/" + (Integer.parseInt(path.substring(7)) + 1)
                        + "'>Next</a></body></html>" : null;
                byte[] body = (dense != null ? dense : robots ? "User-agent: *\nDisallow: /private"
                        : ("<html><head>" + title + "</head><body><a href='/private'>Private</a><h1>Fixture</h1></body></html>"))
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", robots ? "text/plain" : "text/html");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
        try {
            var settings = new ArrayList<>(List.of("--server.address=127.0.0.1",
                    "--server.port=" + Integer.getInteger("fixture.api.port", 8770),
                    "--logging.level.root=ERROR", "--spring.web.resources.add-mappings=false"));
            if (Boolean.getBoolean("fixture.postgres")) {
                settings.addAll(List.of("--spring.autoconfigure.exclude=", "--crawlsight.postgres=true",
                        "--spring.jpa.hibernate.ddl-auto=validate", "--spring.jpa.open-in-view=false"));
            }
            new SpringApplicationBuilder(CrawlSightApplication.class, FixtureConfiguration.class)
                    .web(WebApplicationType.SERVLET).bannerMode(Banner.Mode.OFF)
                    .run(settings.toArray(String[]::new));
        } catch (RuntimeException exception) {
            server.stop(0);
            throw exception;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class FixtureConfiguration {
        @Bean
        DestinationPolicy browserFixtureDestinations() {
            return new DestinationPolicy(host -> List.of(), SITE);
        }
    }
}
