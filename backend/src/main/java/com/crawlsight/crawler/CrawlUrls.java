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
        return normalize(url);
    }

    public static URI normalize(URI url) {
        String scheme = url.getScheme().toLowerCase(Locale.ROOT);
        String host = url.getHost().toLowerCase(Locale.ROOT);
        int port = url.getPort();
        int defaultPort = scheme.equals("https") ? 443 : 80;
        String authority = port == -1 || port == defaultPort ? host : host + ":" + port;
        String path = url.getRawPath().isEmpty() ? "/" : url.getRawPath();
        String query = url.getRawQuery() == null ? "" : "?" + url.getRawQuery();
        URI normalized = URI.create(scheme + "://" + authority + removeDots(path) + query);
        String ascii = normalized.toASCIIString();
        // URI.equals ignores escape case, but evidence keys also use string equality.
        if (ascii.indexOf('%') < 0) return normalized;
        var key = new StringBuilder(ascii);
        for (int i = ascii.indexOf('%'); i >= 0; i = ascii.indexOf('%', i + 3)) {
            for (int j = i + 1; j <= i + 2; j++)
                key.setCharAt(j, Character.toUpperCase(ascii.charAt(j)));
        }
        return URI.create(key.toString());
    }

    /** Reports can contain legacy labels or malformed evidence. Keep these values verbatim. */
    public static String reportIdentity(String value) {
        if (value == null || !value.regionMatches(true, 0, "http", 0, 4)) return value;
        try {
            URI url = URI.create(value);
            return isHttpUrlWithoutCredentials(url) ? normalize(url).toString() : value;
        } catch (IllegalArgumentException invalid) {
            return value;
        }
    }

    // Preserve empty segments and escaped delimiters. URI.normalize collapses repeated slashes.
    private static String removeDots(String path) {
        if (!path.contains("/.")) return path;
        var parts = new java.util.ArrayDeque<String>();
        for (String part : path.substring(1).split("/", -1)) {
            if (part.equals("..")) parts.pollLast();
            else if (!part.equals(".")) parts.addLast(part);
        }
        if (path.endsWith("/.") || path.endsWith("/..")) parts.addLast("");
        return "/" + String.join("/", parts);
    }

    /** Resolve HTTP references while keeping the raw query, fragment and path separators. */
    public static URI resolve(URI base, String value) {
        URI ref = URI.create(value);
        if (ref.isAbsolute()) return ref;
        if (!isHttpUrlWithoutCredentials(base))
            throw new IllegalArgumentException("Invalid HTTP base");
        if (value.startsWith("//")) return URI.create(base.getScheme() + ":" + value);
        String origin = base.getScheme() + "://" + base.getRawAuthority();
        String path = base.getRawPath().isEmpty() ? "/" : base.getRawPath();
        String query = ref.getRawQuery();
        if (ref.getRawPath().isEmpty()) {
            if (query == null) query = base.getRawQuery();
        } else {
            path =
                    removeDots(
                            value.startsWith("/")
                                    ? ref.getRawPath()
                                    : path.substring(0, path.lastIndexOf('/') + 1)
                                            + ref.getRawPath());
        }
        return URI.create(
                origin
                        + path
                        + (query == null ? "" : "?" + query)
                        + (ref.getRawFragment() == null ? "" : "#" + ref.getRawFragment()));
    }
}
