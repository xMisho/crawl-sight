package com.crawlsight.crawler;

import com.crawlsight.http.HttpFetcher;

import crawlercommons.robots.SimpleRobotRules;
import crawlercommons.robots.SimpleRobotRulesParser;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Locale;

record RobotsPolicy(
        SimpleRobotRules rules,
        String error,
        List<String> sitemaps,
        boolean sitemapDeclarationsTruncated) {
    private RobotsPolicy(SimpleRobotRules rules, String error) {
        this(rules, error, List.of(), false);
    }

    private static final int ROBOTS_BODY_LIMIT_BYTES = 512 * 1024;

    private static final int MAX_REDIRECTS = 5;

    // Reuse the original session for every hop, including its origin check, pacing and pinned
    // transport.
    private static HttpFetcher.Response retrieve(URI initial, HttpFetcher.RequestSession requests)
            throws IOException, InterruptedException {
        var visited = new java.util.HashSet<URI>();
        URI current = initial;
        while (true) {
            if (!visited.add(current)) throw new IOException("robots.txt redirect loop");
            var response = requests.fetch(current, ROBOTS_BODY_LIMIT_BYTES);
            switch (response.statusCode()) {
                case 301, 302, 303, 307, 308 -> {
                    if (visited.size() > MAX_REDIRECTS)
                        throw new IOException("robots.txt redirect limit exceeded");
                    var locations = response.headers().allValues("Location");
                    if (locations.size() != 1 || locations.getFirst().isBlank()) {
                        throw new IOException("Missing or ambiguous robots.txt redirect");
                    }
                    try {
                        String location = locations.getFirst().strip();
                        // URI.resolve drops the last path component for a query-only reference.
                        URI next =
                                current.resolve(
                                        location.startsWith("?")
                                                ? current.getRawPath() + location
                                                : location);
                        if (!CrawlUrls.isHttpUrlWithoutCredentials(next)
                                || !CrawlUrls.normalize(next)
                                        .resolve("/")
                                        .equals(CrawlUrls.normalize(initial).resolve("/"))) {
                            throw new IOException(
                                    "robots.txt redirect outside the approved origin");
                        }
                        current = CrawlUrls.normalize(next);
                    } catch (IllegalArgumentException invalid) {
                        throw new IOException("Invalid robots.txt redirect", invalid);
                    }
                }
                default -> {
                    return response;
                }
            }
        }
    }

    static RobotsPolicy load(URI seed, HttpFetcher.RequestSession requests)
            throws InterruptedException {
        URI robotsUrl = seed.resolve("/robots.txt");
        try {
            var response = retrieve(robotsUrl, requests);
            int status = response.statusCode();
            if (status == 204 || status == 404 || status == 410) {
                return new RobotsPolicy(
                        new SimpleRobotRules(SimpleRobotRules.RobotRulesMode.ALLOW_ALL), null);
            }
            if (status != 200) {
                return new RobotsPolicy(null, "HTTP " + status);
            }
            String contentType = response.headers().firstValue("Content-Type").orElse("text/plain");
            if (contentType.split(";", 2)[0].strip().equalsIgnoreCase("text/html")) {
                return new RobotsPolicy(null, "robots.txt returned HTML");
            }
            var parser = new SimpleRobotRulesParser();
            parser.setExactUserAgentMatching(true);
            var declarations =
                    new String(response.body(), java.nio.charset.StandardCharsets.UTF_8)
                            .lines()
                            .map(String::strip)
                            .filter(line -> line.regionMatches(true, 0, "Sitemap:", 0, 8))
                            .map(line -> line.substring(8).strip())
                            .filter(value -> !value.isEmpty())
                            .distinct()
                            .limit(SitemapDiscovery.MAX_DOCUMENTS + 1)
                            .toList();
            return new RobotsPolicy(
                    parser.parseContent(
                            robotsUrl.toString(),
                            response.body(),
                            contentType,
                            List.of(HttpFetcher.PRODUCT_TOKEN.toLowerCase(Locale.ROOT))),
                    null,
                    declarations.stream().limit(SitemapDiscovery.MAX_DOCUMENTS).toList(),
                    declarations.size() > SitemapDiscovery.MAX_DOCUMENTS);
        } catch (IOException exception) {
            String message = exception.getMessage();
            return new RobotsPolicy(
                    null, message == null ? exception.getClass().getSimpleName() : message);
        }
    }

    boolean allows(URI url) {
        return rules != null && rules.isAllowed(url.toASCIIString());
    }
}
