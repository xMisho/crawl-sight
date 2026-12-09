package com.crawlsight.inspection;

import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.model.PageInspection;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.IllformedLocaleException;
import java.util.regex.Pattern;

@Component
public class HtmlPageParser {
    private static final Pattern CHARSET = Pattern.compile(
            "(?:^|;)\\s*charset\\s*=\\s*\"?([^;\"\\s]+)", Pattern.CASE_INSENSITIVE);

    private static final Pattern CANONICAL_REL = Pattern.compile("(?i)(?:^|\\s)canonical(?:$|\\s)");

    private static final Pattern ALTERNATE_REL = Pattern.compile("(?i)(?:^|\\s)alternate(?:$|\\s)");

    public PageInspection parse(URI url, int statusCode, String contentType, byte[] body) throws IOException {
        return parse(url, statusCode, contentType, body, List.of(), null);
    }

    PageInspection parse(URI url, int statusCode, String contentType, byte[] body,
                         List<String> xRobotsTags, PageInspection.UrlDeclaration redirectLocation) throws IOException {
        String mediaType = contentType.split(";", 2)[0].strip();

        if (!mediaType.equalsIgnoreCase("text/html") && !mediaType.equalsIgnoreCase("application/xhtml+xml")) {
            return new PageInspection(statusCode, "", "", List.of(), "", List.of(), false, List.of(),
                    List.of(), List.of(), List.of(), xRobotsTags, redirectLocation);
        }

        Document page = Jsoup.parse(new ByteArrayInputStream(body), charset(contentType), url.toString());
        Element description = page.selectFirst("head meta[name=description]");
        List<PageInspection.UrlDeclaration> canonicals = page.select("head link[rel]").stream()
                .filter(element -> CANONICAL_REL.matcher(element.attr("rel")).find())
                .map(element -> new PageInspection.UrlDeclaration(element.attr("href"), resolveLink(element)))
                .toList();
        String canonical = canonicals.stream()
                .filter(declaration -> declaration.resolvedUrl() != null)
                .map(declaration -> declaration.resolvedUrl().toString())
                .findFirst()
                .orElse("");
        List<String> metaRobots = page.select("head meta[name=robots]").stream()
                .map(element -> element.attr("content"))
                .toList();

        List<PageInspection.Heading> headings = page.select("h1, h2, h3, h4, h5, h6").stream()
                .map(element -> new PageInspection.Heading(element.normalName(), element.text()))
                .toList();
        List<String> links = page.select("a[href]").stream()
                .filter(element -> !element.attr("href").isBlank() && !element.attr("href").strip().startsWith("#"))
                .map(element -> element.absUrl("href").split("#", 2)[0])
                .filter(link -> sameOrigin(link, url))
                .distinct()
                .toList();

        var alternates = new LinkedHashSet<PageInspection.Hreflang>();
        List<PageInspection.InvalidHreflang> invalidAlternates = new ArrayList<>();
        for (Element element : page.select("head link[rel][hreflang]")) {
            if (!ALTERNATE_REL.matcher(element.attr("rel")).find()) {
                continue;
            }
            String rawLanguage = element.attr("hreflang");
            String language = rawLanguage.strip();
            URI target = resolveLink(element);
            if (!validLanguageTag(language)) {
                invalidAlternates.add(new PageInspection.InvalidHreflang(rawLanguage, element.attr("href"),
                        "Missing or malformed language tag"));
            } else if (target == null) {
                invalidAlternates.add(new PageInspection.InvalidHreflang(rawLanguage, element.attr("href"),
                        "Missing or invalid HTTP(S) target"));
            } else {
                alternates.add(new PageInspection.Hreflang(language, target));
            }
        }

        return new PageInspection(statusCode, page.title(),
                description == null ? "" : description.attr("content"), headings,
                canonical, links, true, List.copyOf(alternates), canonicals, List.copyOf(invalidAlternates),
                metaRobots, xRobotsTags, redirectLocation);
    }

    private static boolean validLanguageTag(String language) {
        if (language.isEmpty()) {
            return false;
        }
        try {
            new Locale.Builder().setLanguageTag(language);
            return true;
        } catch (IllformedLocaleException ignored) {
            return false;
        }
    }

    private static URI resolveLink(Element element) {
        if (element.attr("href").isBlank()) {
            return null;
        }
        try {
            URI target = URI.create(element.absUrl("href"));
            return CrawlUrls.isHttpUrlWithoutCredentials(target) ? target : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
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
            return CrawlUrls.isHttpUrlWithoutCredentials(target)
                    && page.getScheme().equalsIgnoreCase(target.getScheme())
                    && page.getHost().equalsIgnoreCase(target.getHost())
                    && effectivePort(page) == effectivePort(target);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static int effectivePort(URI url) {
        if (url.getPort() != -1) {
            return url.getPort();
        }
        return "https".equalsIgnoreCase(url.getScheme()) ? 443 : 80;
    }
}
