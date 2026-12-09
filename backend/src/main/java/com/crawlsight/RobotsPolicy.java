package com.crawlsight;

import crawlercommons.robots.SimpleRobotRules;
import crawlercommons.robots.SimpleRobotRulesParser;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Locale;

record RobotsPolicy(SimpleRobotRules rules, String error) {
    static RobotsPolicy load(PageInspector inspector, URI seed) throws InterruptedException {
        URI robotsUrl = seed.resolve("/robots.txt");
        try {
            var response = inspector.fetch(robotsUrl);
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
            return new RobotsPolicy(parser.parseContent(robotsUrl.toString(), response.body(),
                    contentType, List.of(PageInspector.PRODUCT_TOKEN.toLowerCase(Locale.ROOT))), null);
        } catch (IOException exception) {
            return new RobotsPolicy(null, exception.getClass().getSimpleName());
        }
    }

    boolean allows(URI url) {
        return rules != null && rules.isAllowed(url.toASCIIString());
    }
}
