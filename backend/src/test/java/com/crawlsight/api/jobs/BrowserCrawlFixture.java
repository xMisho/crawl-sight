package com.crawlsight.api.jobs;

import com.crawlsight.CrawlSightApplication;
import com.crawlsight.analysis.SeoAuditEngine;
import com.crawlsight.crawler.SiteCrawler;
import com.sun.net.httpserver.HttpServer;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class BrowserCrawlFixture {
    private static final URI SITE = URI.create("http://127.0.0.1:8769/");

    private BrowserCrawlFixture() {}

    public static void main(String[] args) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", SITE.getPort()), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                boolean robots = "/robots.txt".equals(exchange.getRequestURI().getPath());
                byte[] body = (robots ? "User-agent: *\nDisallow: /private"
                        : "<html><head></head><body><a href='/private'>Private</a><h1>Fixture</h1></body></html>")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", robots ? "text/plain" : "text/html");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
        try {
            new SpringApplicationBuilder(CrawlSightApplication.class, FixtureConfiguration.class)
                    .web(WebApplicationType.SERVLET).bannerMode(Banner.Mode.OFF)
                    .run("--server.address=127.0.0.1", "--server.port=8770", "--logging.level.root=ERROR",
                         "--spring.web.resources.add-mappings=false");
        } catch (RuntimeException exception) {
            server.stop(0);
            throw exception;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class FixtureConfiguration {
        @Bean
        @Primary
        CrawlJobService browserFixtureJobs(SiteCrawler crawler, SeoAuditEngine audits) {
            return CrawlJobConfiguration.createJobs(new DestinationPolicy(host -> List.of(), SITE), crawler, audits);
        }
    }
}
