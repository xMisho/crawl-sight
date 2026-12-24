package com.crawlsight.http;

import com.crawlsight.api.jobs.DestinationPolicy.ApprovedDestination;
import com.crawlsight.crawler.CrawlUrls;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;

import javax.net.ssl.SSLContext;

@Component
public class HttpFetcher {
    public static final Duration DEFAULT_DELAY = Duration.ofSeconds(1);
    public static final String PRODUCT_TOKEN = "CrawlSight";
    static final String USER_AGENT = PRODUCT_TOKEN + "/" + com.crawlsight.Release.VERSION;

    private final RequestPacer pacer = new RequestPacer();

    private final HttpClient client =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();

    public Response fetch(URI url, int maxBodyBytes) throws IOException, InterruptedException {
        try (var session = openSession(url, DEFAULT_DELAY)) {
            return session.fetch(url, maxBodyBytes);
        }
    }

    public RequestSession openSession(URI url, Duration delay) {
        return openSession(originOf(url), delay, null);
    }

    public RequestSession openApprovedSession(ApprovedDestination destination, Duration delay)
            throws IOException {
        URI origin = originOf(destination.url());
        try {
            return openSession(
                    origin,
                    delay,
                    new PinnedHttpTransport(
                            origin, destination.addresses(), SSLContext.getDefault()));
        } catch (NoSuchAlgorithmException exception) {
            throw new IOException("Could not initialize TLS.", exception);
        }
    }

    private RequestSession openSession(URI origin, Duration delay, PinnedHttpTransport transport) {
        try {
            if (delay.isNegative() || delay.isZero()) {
                throw new IllegalArgumentException("The request delay must be positive.");
            }
            return new RequestSession(origin, pacer.open(origin, delay), transport);
        } catch (RuntimeException exception) {
            if (transport != null) transport.close();
            throw exception;
        }
    }

    private static URI originOf(URI url) {
        if (!CrawlUrls.isHttpUrlWithoutCredentials(url)) {
            throw new IllegalArgumentException(
                    "Enter an absolute HTTP or HTTPS URL without credentials.");
        }
        return CrawlUrls.normalize(url).resolve("/");
    }

    private Response send(URI url, int maxBodyBytes) throws IOException, InterruptedException {
        HttpRequest request =
                HttpRequest.newBuilder(url)
                        .timeout(Duration.ofSeconds(15))
                        .header("User-Agent", USER_AGENT)
                        .GET()
                        .build();
        var response = client.send(request, info -> new BoundedBodySubscriber(maxBodyBytes));
        return new Response(response.statusCode(), response.headers(), response.body());
    }

    public record Response(int statusCode, HttpHeaders headers, byte[] body) {}

    public final class RequestSession implements AutoCloseable {
        private final URI origin;
        private final RequestPacer.Session pacing;
        private final PinnedHttpTransport transport;
        private boolean closed;

        private RequestSession(
                URI origin, RequestPacer.Session pacing, PinnedHttpTransport transport) {
            this.origin = origin;
            this.pacing = pacing;
            this.transport = transport;
        }

        public synchronized Response fetch(URI url, int maxBodyBytes)
                throws IOException, InterruptedException {
            if (closed) {
                throw new IllegalStateException("The HTTP request session has closed.");
            }
            if (!origin.equals(originOf(url))) {
                throw new IllegalArgumentException(
                        "The request URL must match the HTTP session origin.");
            }
            return pacing.request(
                    () ->
                            transport == null
                                    ? send(url, maxBodyBytes)
                                    : transport.fetch(url, maxBodyBytes));
        }

        @Override
        public synchronized void close() {
            if (!closed) {
                closed = true;
                try {
                    if (transport != null) transport.close();
                } finally {
                    pacing.close();
                }
            }
        }
    }
}
