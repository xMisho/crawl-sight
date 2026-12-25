package com.crawlsight.inspection;

import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.http.HttpFetcher;
import com.crawlsight.model.PageInspection;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;

@Component
public class PageInspector {
    public static final int PAGE_BODY_LIMIT_BYTES = 2 * 1024 * 1024;

    private final HttpFetcher fetcher;
    private final HtmlPageParser parser;

    public PageInspector(HttpFetcher fetcher, HtmlPageParser parser) {
        this.fetcher = fetcher;
        this.parser = parser;
    }

    public PageInspection inspect(URI url) throws IOException, InterruptedException {
        return inspectResponse(url, fetcher.fetch(url, PAGE_BODY_LIMIT_BYTES));
    }

    public PageInspection inspect(URI url, HttpFetcher.RequestSession requests)
            throws IOException, InterruptedException {
        return inspectResponse(url, requests.fetch(url, PAGE_BODY_LIMIT_BYTES));
    }

    private PageInspection inspectResponse(URI url, HttpFetcher.Response response)
            throws IOException {
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        int status = response.statusCode();
        var redirect =
                status >= 300 && status < 400
                        ? response.headers()
                                .firstValue("Location")
                                .map(value -> resolveLocation(url, value))
                                .orElse(null)
                        : null;
        return parser.parse(
                url,
                status,
                contentType,
                response.body(),
                response.headers().allValues("X-Robots-Tag"),
                redirect);
    }

    private static PageInspection.UrlDeclaration resolveLocation(URI source, String rawValue) {
        URI destination = null;
        if (!rawValue.isBlank()) {
            try {
                destination = CrawlUrls.resolve(source, rawValue);
            } catch (IllegalArgumentException ignored) {
                // Keep the header value even when it cannot be resolved.
            }
        }
        return new PageInspection.UrlDeclaration(rawValue, destination);
    }
}
