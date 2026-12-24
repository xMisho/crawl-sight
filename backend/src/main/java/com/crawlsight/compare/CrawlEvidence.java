package com.crawlsight.compare;

import com.crawlsight.crawler.CrawlUrls;

import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.Map;

public final class CrawlEvidence {
    private final Map<URI, JsonNode> coverage;

    CrawlEvidence(Map<URI, JsonNode> coverage) {
        this.coverage = Map.copyOf(coverage);
    }

    public static URI url(String value) {
        URI uri = URI.create(value);
        if (!CrawlUrls.isHttpUrlWithoutCredentials(uri)) {
            throw new IllegalArgumentException("Invalid HTTP(S) URL in report: " + value);
        }
        return CrawlUrls.normalize(uri);
    }

    JsonNode observation(URI url) {
        return coverage.get(url);
    }

    public JsonNode successfulHtml(URI url) {
        JsonNode row = coverage.get(url);
        if (!successfulResponse(url) || !row.path("html").isObject()) {
            return null;
        }
        return row.path("html");
    }

    public boolean successfulResponse(URI url) {
        JsonNode row = coverage.get(url);
        return row != null
                && row.path("state").asString("").equals("FETCHED")
                && row.path("statusCode").isIntegralNumber()
                && row.path("statusCode").asInt() >= 200
                && row.path("statusCode").asInt() < 300;
    }
}
