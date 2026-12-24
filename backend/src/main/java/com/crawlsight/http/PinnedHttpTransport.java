package com.crawlsight.http;

import com.crawlsight.crawler.CrawlUrls;

import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.async.methods.SimpleRequestBuilder;
import org.apache.hc.client5.http.async.methods.SimpleRequestProducer;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.client5.http.impl.async.HttpAsyncClients;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManagerBuilder;
import org.apache.hc.client5.http.impl.routing.DefaultRoutePlanner;
import org.apache.hc.client5.http.ssl.ClientTlsStrategyBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.nio.entity.AbstractBinAsyncEntityConsumer;
import org.apache.hc.core5.http.nio.support.BasicResponseConsumer;
import org.apache.hc.core5.http2.HttpVersionPolicy;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.reactor.IOReactorConfig;
import org.apache.hc.core5.util.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpHeaders;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.net.ssl.SSLContext;

final class PinnedHttpTransport implements AutoCloseable {
    private final URI origin;
    private final CloseableHttpAsyncClient client;

    PinnedHttpTransport(URI origin, List<InetAddress> approvedAddresses, SSLContext sslContext) {
        this.origin = origin;
        var manager =
                PoolingAsyncClientConnectionManagerBuilder.create()
                        .setDnsResolver(new ApprovedAddresses(origin.getHost(), approvedAddresses))
                        .setTlsStrategy(
                                ClientTlsStrategyBuilder.create()
                                        .setSslContext(sslContext)
                                        .buildAsync())
                        .setDefaultTlsConfig(
                                TlsConfig.custom()
                                        .setVersionPolicy(HttpVersionPolicy.FORCE_HTTP_1)
                                        .build())
                        .setDefaultConnectionConfig(
                                ConnectionConfig.custom()
                                        .setConnectTimeout(Timeout.ofSeconds(5))
                                        .build())
                        .setMaxConnTotal(1)
                        .setMaxConnPerRoute(1)
                        .build();
        client =
                HttpAsyncClients.custom()
                        .setConnectionManager(manager)
                        .setRoutePlanner(new DefaultRoutePlanner(null))
                        .setIOReactorConfig(IOReactorConfig.custom().setIoThreadCount(1).build())
                        .setUserAgent(HttpFetcher.USER_AGENT)
                        .disableRedirectHandling()
                        .disableAutomaticRetries()
                        .disableCookieManagement()
                        .disableAuthCaching()
                        .disableContentCompression()
                        .build();
        client.start();
    }

    HttpFetcher.Response fetch(URI url, int maxBodyBytes) throws IOException, InterruptedException {
        if (!CrawlUrls.isHttpUrlWithoutCredentials(url)
                || !origin.equals(CrawlUrls.normalize(url).resolve("/"))) {
            throw new IllegalArgumentException("The request URL must match the approved origin.");
        }
        if (Thread.interrupted()) throw new InterruptedException();
        var request = SimpleRequestProducer.create(SimpleRequestBuilder.get(url).build());
        var result =
                client.execute(
                        request, new BasicResponseConsumer<>(new BoundedBody(maxBodyBytes)), null);
        try {
            var message = result.get(15, TimeUnit.SECONDS);
            var response = message.getHead();
            var headers = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
            for (var header : response.getHeaders()) {
                headers.computeIfAbsent(header.getName(), ignored -> new ArrayList<>())
                        .add(header.getValue());
            }
            byte[] body = message.getBody();
            return new HttpFetcher.Response(
                    response.getCode(),
                    HttpHeaders.of(headers, (name, value) -> true),
                    body == null ? new byte[0] : body);
        } catch (InterruptedException exception) {
            result.cancel(true);
            throw exception;
        } catch (TimeoutException exception) {
            result.cancel(true);
            throw new IOException("HTTP request timed out.", exception);
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof IOException io) throw io;
            throw new IOException("HTTP request failed.", exception.getCause());
        }
    }

    @Override
    public void close() {
        client.close(CloseMode.GRACEFUL);
    }

    private record ApprovedAddresses(String hostname, List<InetAddress> addresses)
            implements DnsResolver {
        private ApprovedAddresses {
            // HttpClient represents an IPv6 literal as an unbracketed host.
            hostname = unbracket(hostname);
            addresses = List.copyOf(addresses);
        }

        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            check(host);
            return addresses.toArray(InetAddress[]::new);
        }

        @Override
        public String resolveCanonicalHostname(String host) throws UnknownHostException {
            check(host);
            return host;
        }

        private void check(String host) throws UnknownHostException {
            if (!hostname.equalsIgnoreCase(unbracket(host))) {
                throw new UnknownHostException("Host is outside the approved origin.");
            }
        }

        private static String unbracket(String host) {
            return host.startsWith("[") && host.endsWith("]")
                    ? host.substring(1, host.length() - 1)
                    : host;
        }
    }

    private static final class BoundedBody extends AbstractBinAsyncEntityConsumer<byte[]> {
        private final int limit;
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();

        private BoundedBody(int limit) {
            this.limit = limit;
        }

        @Override
        protected void streamStart(ContentType contentType) {}

        @Override
        protected int capacityIncrement() {
            return 8192;
        }

        @Override
        protected void data(ByteBuffer source, boolean endOfStream) throws IOException {
            int length = source.remaining();
            if (length > limit - body.size()) {
                throw new IOException("HTTP response body exceeds " + limit + " bytes.");
            }
            byte[] chunk = new byte[length];
            source.get(chunk);
            body.writeBytes(chunk);
        }

        @Override
        protected byte[] generateContent() {
            return body.toByteArray();
        }

        @Override
        public void releaseResources() {
            body.reset();
        }
    }
}
