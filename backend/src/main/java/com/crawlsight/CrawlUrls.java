package com.crawlsight;

import java.net.URI;
import java.util.Locale;

final class CrawlUrls {
    private CrawlUrls() {}

    static boolean isHttpUrlWithoutCredentials(URI url) {
        return url.getHost() != null && url.getPort() <= 65535 && url.getUserInfo() == null
                && ("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()));
    }

    static URI normalize(URI url) {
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
