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
    public static final Duration DEFAULT_DELAY = Duration.ofSeconds(1);
    public static final String PRODUCT_TOKEN = "CrawlSight";

    private final RequestPacer pacer = new RequestPacer();

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public HttpResponse<byte[]> fetch(URI url, int maxBodyBytes) throws IOException, InterruptedException {
        try (var session = openSession(url, DEFAULT_DELAY)) {
            return session.fetch(url, maxBodyBytes);
        }
    }

    public RequestSession openSession(URI url, Duration delay) {
        if (delay.isNegative() || delay.isZero()) {
            throw new IllegalArgumentException("The request delay must be positive.");
        }
        URI origin = originOf(url);
        return new RequestSession(origin, pacer.open(origin, delay));
    }

    private static URI originOf(URI url) {
        if (!CrawlUrls.isHttpUrlWithoutCredentials(url)) {
            throw new IllegalArgumentException("Enter an absolute HTTP or HTTPS URL without credentials.");
        }
        return CrawlUrls.normalize(url).resolve("/");
    }

    private HttpResponse<byte[]> send(URI url, int maxBodyBytes) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(url)
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", PRODUCT_TOKEN + "/0.1")
                .GET()
                .build();
        return client.send(request, info -> new BoundedBodySubscriber(maxBodyBytes));
    }

    public final class RequestSession implements AutoCloseable {
        private final URI origin;
        private final RequestPacer.Session pacing;
        private boolean closed;

        private RequestSession(URI origin, RequestPacer.Session pacing) {
            this.origin = origin;
            this.pacing = pacing;
        }

        public synchronized HttpResponse<byte[]> fetch(URI url, int maxBodyBytes)
                throws IOException, InterruptedException {
            if (closed) {
                throw new IllegalStateException("The HTTP request session has closed.");
            }
            if (!origin.equals(originOf(url))) {
                throw new IllegalArgumentException("The request URL must match the HTTP session origin.");
            }
            return pacing.request(() -> send(url, maxBodyBytes));
        }

        @Override
        public synchronized void close() {
            if (!closed) {
                pacing.close();
                closed = true;
            }
        }
    }
}
