package com.crawlsight.api.jobs;

import com.crawlsight.crawler.CrawlUrls;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class DestinationPolicy {
    private final Resolver resolver;
    private final URI fixtureOrigin;

    public DestinationPolicy() {
        this(host -> List.of(InetAddress.getAllByName(host)));
    }

    DestinationPolicy(Resolver resolver) {
        this(resolver, null);
    }

    // Package-private fixture hook. Production configuration uses the public constructor.
    DestinationPolicy(Resolver resolver, URI fixtureOrigin) {
        this.resolver = Objects.requireNonNull(resolver);
        if (fixtureOrigin != null
                && (!fixtureOrigin.equals(CrawlUrls.normalize(fixtureOrigin).resolve("/"))
                        || !"127.0.0.1".equals(fixtureOrigin.getHost())
                        || !"http".equals(fixtureOrigin.getScheme())
                        || fixtureOrigin.getPort() < 1)) {
            throw new IllegalArgumentException(
                    "A fixture must be an exact HTTP loopback origin with a port.");
        }
        this.fixtureOrigin = fixtureOrigin;
    }

    public ApprovedDestination approve(URI requested) {
        if (requested == null || !CrawlUrls.isHttpUrlWithoutCredentials(requested)) {
            throw new IllegalArgumentException("Use an absolute HTTP(S) URL without credentials.");
        }
        URI url = CrawlUrls.normalize(requested);
        if (fixtureOrigin != null && fixtureOrigin.equals(url.resolve("/"))) {
            return new ApprovedDestination(url, List.of(fixtureAddress()));
        }
        if (url.getPort() != -1) throw prohibited();
        String host = url.getHost().toLowerCase(Locale.ROOT);
        if (host.contains("%")) throw prohibited();
        String name = host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
        if (!host.startsWith("[")
                && (!name.contains(".")
                        || name.endsWith(".localhost")
                        || name.endsWith(".local")
                        || name.endsWith(".internal")
                        || name.endsWith(".home.arpa"))) {
            throw prohibited();
        }
        try {
            List<InetAddress> addresses = List.copyOf(resolver.resolve(host));
            if (addresses.isEmpty() || addresses.stream().anyMatch(address -> !isPublic(address))) {
                throw prohibited();
            }
            return new ApprovedDestination(url, addresses);
        } catch (UnknownHostException exception) {
            throw prohibited();
        }
    }

    private static InetAddress fixtureAddress() {
        try {
            return InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
        } catch (UnknownHostException exception) {
            throw new AssertionError(exception);
        }
    }

    private static boolean isPublic(InetAddress address) {
        byte[] bytes = address.getAddress();
        int first = bytes[0] & 255;
        int second = bytes[1] & 255;
        int third = bytes[2] & 255;
        int fourth = bytes[3] & 255;
        if (bytes.length == 4) {
            return first != 0
                    && first != 10
                    && first != 127
                    && first < 224
                    && !(first == 100 && second >= 64 && second <= 127)
                    && !(first == 169 && second == 254)
                    && !(first == 172 && second >= 16 && second <= 31)
                    && !(first == 192
                            && (second == 168
                                    || (second == 0 && (third == 0 || third == 2))
                                    || (second == 88 && third == 99)))
                    && !(first == 198
                            && (second == 18 || second == 19 || (second == 51 && third == 100)))
                    && !(first == 203 && second == 0 && third == 113);
        }
        // Accept global unicast space, excluding special-purpose and transition prefixes.
        return (first & 0xe0) == 0x20
                && !(first == 0x20 && second == 2)
                && !(first == 0x20
                        && second == 1
                        && (third < 2 || (third == 0x0d && fourth == 0xb8)))
                && !(first == 0x3f && second == 0xff);
    }

    private static ProhibitedDestinationException prohibited() {
        return new ProhibitedDestinationException();
    }

    @FunctionalInterface
    interface Resolver {
        List<InetAddress> resolve(String hostname) throws UnknownHostException;
    }

    public static final class ApprovedDestination {
        private final URI url;
        private final List<InetAddress> addresses;

        private ApprovedDestination(URI url, List<InetAddress> addresses) {
            this.url = url;
            this.addresses = addresses;
        }

        public URI url() {
            return url;
        }

        public List<InetAddress> addresses() {
            return addresses;
        }
    }

    public static final class ProhibitedDestinationException extends IllegalArgumentException {
        private ProhibitedDestinationException() {
            super("The crawl destination is not permitted.");
        }
    }
}
