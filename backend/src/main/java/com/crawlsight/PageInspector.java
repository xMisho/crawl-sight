package com.crawlsight;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

@Component
public class PageInspector {
    static final String PRODUCT_TOKEN = "CrawlSight";

    static final int PAGE_BODY_LIMIT_BYTES = 2 * 1024 * 1024;

    private static final Pattern CHARSET = Pattern.compile(
            "(?:^|;)\\s*charset\\s*=\\s*\"?([^;\"\\s]+)", Pattern.CASE_INSENSITIVE);

    private static final Pattern CANONICAL_REL = Pattern.compile("(?i)(?:^|\\s)canonical(?:$|\\s)");

    private static final Pattern ALTERNATE_REL = Pattern.compile("(?i)(?:^|\\s)alternate(?:$|\\s)");

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public PageInspection inspect(URI url) throws IOException, InterruptedException {
        if (!isHttpUrl(url) || url.getUserInfo() != null) {
            throw new IllegalArgumentException("Enter an absolute HTTP or HTTPS URL without credentials.");
        }

        HttpResponse<byte[]> response = fetch(url, PAGE_BODY_LIMIT_BYTES);
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        String mediaType = contentType.split(";", 2)[0].strip();

        if (!mediaType.equalsIgnoreCase("text/html") && !mediaType.equalsIgnoreCase("application/xhtml+xml")) {
            return new PageInspection(response.statusCode(), "", "", List.of(), "", List.of(), false, List.of());
        }

        Document page = Jsoup.parse(new ByteArrayInputStream(response.body()), charset(contentType), url.toString());
        Element description = page.selectFirst("head meta[name=description]");
        Element canonical = page.select("head link[rel][href]").stream()
                .filter(element -> !element.attr("href").isBlank())
                .filter(element -> CANONICAL_REL.matcher(element.attr("rel")).find())
                .findFirst()
                .orElse(null);

        List<PageInspection.Heading> headings = page.select("h1, h2, h3, h4, h5, h6").stream()
                .map(element -> new PageInspection.Heading(element.normalName(), element.text()))
                .toList();
        List<String> links = page.select("a[href]").stream()
                .filter(element -> !element.attr("href").isBlank() && !element.attr("href").strip().startsWith("#"))
                .map(element -> element.absUrl("href").split("#", 2)[0])
                .filter(link -> sameOrigin(link, url))
                .distinct()
                .toList();

        List<PageInspection.Hreflang> alternates = page.select("head link[rel][hreflang][href]").stream()
                .filter(element -> ALTERNATE_REL.matcher(element.attr("rel")).find())
                .map(PageInspector::readHreflang)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        return new PageInspection(response.statusCode(), page.title(),
                description == null ? "" : description.attr("content"), headings,
                canonical == null ? "" : canonical.absUrl("href"), links, true, alternates);
    }

    private static PageInspection.Hreflang readHreflang(Element element) {
        String language = element.attr("hreflang").strip();
        if (language.isEmpty() || element.attr("href").isBlank()) {
            return null;
        }
        try {
            URI target = URI.create(element.absUrl("href"));
            if (isHttpUrl(target) && target.getUserInfo() == null) {
                return new PageInspection.Hreflang(language, target);
            }
        } catch (IllegalArgumentException ignored) {
            // A malformed declaration cannot identify a target page.
        }
        return null;
    }

    HttpResponse<byte[]> fetch(URI url, int maxBodyBytes) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(url)
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", PRODUCT_TOKEN + "/0.1")
                .GET()
                .build();
        return client.send(request, info -> new BoundedBodySubscriber(maxBodyBytes));
    }

    private static String charset(String contentType) {
        var match = CHARSET.matcher(contentType);
        if (!match.find()) {
            return null;
        }
        try {
            return Charset.forName(match.group(1)).name();
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static boolean sameOrigin(String link, URI page) {
        try {
            URI target = URI.create(link);
            return isHttpUrl(target) && target.getUserInfo() == null
                    && page.getScheme().equalsIgnoreCase(target.getScheme())
                    && page.getHost().equalsIgnoreCase(target.getHost())
                    && effectivePort(page) == effectivePort(target);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static boolean isHttpUrl(URI url) {
        return url.getHost() != null && url.getPort() <= 65535
                && ("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()));
    }

    private static int effectivePort(URI url) {
        if (url.getPort() != -1) {
            return url.getPort();
        }
        return "https".equalsIgnoreCase(url.getScheme()) ? 443 : 80;
    }
}
