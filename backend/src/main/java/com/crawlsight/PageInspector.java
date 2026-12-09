package com.crawlsight;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;

@Component
public class PageInspector {
    static final int PAGE_BODY_LIMIT_BYTES = 2 * 1024 * 1024;

    private final HttpFetcher fetcher;
    private final HtmlPageParser parser;

    public PageInspector(HttpFetcher fetcher, HtmlPageParser parser) {
        this.fetcher = fetcher;
        this.parser = parser;
    }

    public PageInspection inspect(URI url) throws IOException, InterruptedException {
        var response = fetcher.fetch(url, PAGE_BODY_LIMIT_BYTES);
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        return parser.parse(url, response.statusCode(), contentType, response.body());
    }
}
