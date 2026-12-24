package com.crawlsight.crawler;

import java.net.URI;
import java.util.Locale;

public final class CrawlUrls {
    private CrawlUrls() {}

    public static boolean isHttpUrlWithoutCredentials(URI url) {
        return url.getHost() != null
                && url.getPort() <= 65535
                && url.getUserInfo() == null
                && ("http".equalsIgnoreCase(url.getScheme())
                        || "https".equalsIgnoreCase(url.getScheme()));
    }

    public static boolean isRedirect(int status) {
        return switch (status) {
            case 300, 301, 302, 303, 307, 308 -> true;
            default -> false;
        };
    }

    /**
     * Match the ASCII representation used in canonical evidence without decoding reserved escapes.
     */
    public static URI canonicalIdentity(URI url) {
        return URI.create(normalize(url).toASCIIString());
    }

    public static URI normalize(URI url) {
        String scheme = url.getScheme().toLowerCase(Locale.ROOT);
        String host = url.getHost().toLowerCase(Locale.ROOT);
        int port = url.getPort();
        int defaultPort = scheme.equals("https") ? 443 : 80;
        String authority = port == -1 || port == defaultPort ? host : host + ":" + port;
        String path = url.getRawPath().isEmpty() ? "/" : url.getRawPath();
        String query = url.getRawQuery() == null ? "" : "?" + url.getRawQuery();
        return URI.create(scheme + "://" + authority + path + query).normalize();
    }
}
