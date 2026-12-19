package com.crawlsight.crawler;

import com.crawlsight.http.HttpFetcher;

import crawlercommons.robots.SimpleRobotRules;
import crawlercommons.robots.SimpleRobotRulesParser;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Locale;

record RobotsPolicy(SimpleRobotRules rules, String error, List<String> sitemaps, boolean sitemapDeclarationsTruncated) {
    private RobotsPolicy(SimpleRobotRules rules, String error) {
        this(rules, error, List.of(), false);
    }
    private static final int ROBOTS_BODY_LIMIT_BYTES = 512 * 1024;

    static RobotsPolicy load(URI seed, HttpFetcher.RequestSession requests) throws InterruptedException {
        URI robotsUrl = seed.resolve("/robots.txt");
        try {
            var response = requests.fetch(robotsUrl, ROBOTS_BODY_LIMIT_BYTES);
            int status = response.statusCode();
            if (status == 404 || status == 410) {
                return new RobotsPolicy(new SimpleRobotRules(SimpleRobotRules.RobotRulesMode.ALLOW_ALL), null);
            }
            if (status != 200 && status != 204) {
                return new RobotsPolicy(null, "HTTP " + status);
            }
            String contentType = response.headers().firstValue("Content-Type").orElse("text/plain");
            if (contentType.split(";", 2)[0].strip().equalsIgnoreCase("text/html")) {
                return new RobotsPolicy(null, "robots.txt returned HTML");
            }
            var parser = new SimpleRobotRulesParser();
            parser.setExactUserAgentMatching(true);
            var declarations = new String(response.body(), java.nio.charset.StandardCharsets.UTF_8).lines()
                    .map(String::strip).filter(line -> line.regionMatches(true, 0, "Sitemap:", 0, 8))
                    .map(line -> line.substring(8).strip()).filter(value -> !value.isEmpty())
                    .distinct().limit(SitemapDiscovery.MAX_DOCUMENTS + 1).toList();
            return new RobotsPolicy(parser.parseContent(robotsUrl.toString(), response.body(),
                    contentType, List.of(HttpFetcher.PRODUCT_TOKEN.toLowerCase(Locale.ROOT))), null,
                    declarations.stream().limit(SitemapDiscovery.MAX_DOCUMENTS).toList(),
                    declarations.size() > SitemapDiscovery.MAX_DOCUMENTS);
        } catch (IOException exception) {
            String message = exception.getMessage();
            return new RobotsPolicy(null, message == null ? exception.getClass().getSimpleName() : message);
        }
    }

    boolean allows(URI url) {
        return rules != null && rules.isAllowed(url.toASCIIString());
    }
}
