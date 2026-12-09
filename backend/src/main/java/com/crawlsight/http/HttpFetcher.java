package com.crawlsight.http;

import com.crawlsight.crawler.CrawlUrls;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@Component
public class HttpFetcher {
    public static final String PRODUCT_TOKEN = "CrawlSight";

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public HttpResponse<byte[]> fetch(URI url, int maxBodyBytes) throws IOException, InterruptedException {
        if (!CrawlUrls.isHttpUrlWithoutCredentials(url)) {
            throw new IllegalArgumentException("Enter an absolute HTTP or HTTPS URL without credentials.");
        }
        HttpRequest request = HttpRequest.newBuilder(url)
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", PRODUCT_TOKEN + "/0.1")
                .GET()
                .build();
        return client.send(request, info -> new BoundedBodySubscriber(maxBodyBytes));
    }
}
