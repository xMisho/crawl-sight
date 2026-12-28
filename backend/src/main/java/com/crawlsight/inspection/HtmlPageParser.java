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
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class HtmlPageParser {
    private static final Pattern CHARSET =
            Pattern.compile("(?:^|;)\\s*charset\\s*=\\s*\"?([^;\"\\s]+)", Pattern.CASE_INSENSITIVE);

    private static final Pattern CANONICAL_REL = Pattern.compile("(?i)(?:^|\\s)canonical(?:$|\\s)");

    private static final Pattern ALTERNATE_REL = Pattern.compile("(?i)(?:^|\\s)alternate(?:$|\\s)");

    // HTML shadow hosts from the DOM standard, plus autonomous custom elements.
    private static final Set<String> SHADOW_HOSTS =
            Set.of("article", "aside", "blockquote", "body", "div", "footer", "h1", "h2", "h3",
                    "h4", "h5", "h6", "header", "main", "nav", "p", "section", "span");

    private static final Set<String> RESERVED_CUSTOM_NAMES =
            Set.of("annotation-xml", "color-profile", "font-face", "font-face-src",
                    "font-face-uri", "font-face-format", "font-face-name", "missing-glyph");

    public PageInspection parse(URI url, int statusCode, String contentType, byte[] body)
            throws IOException {
        return parse(url, statusCode, contentType, body, List.of(), null);
    }

    PageInspection parse(
            URI url,
            int statusCode,
            String contentType,
            byte[] body,
            List<String> xRobotsTags,
            PageInspection.UrlDeclaration redirectLocation)
            throws IOException {
        String mediaType = contentType.split(";", 2)[0].strip();

        if (!mediaType.equalsIgnoreCase("text/html")
                && !mediaType.equalsIgnoreCase("application/xhtml+xml")) {
            return new PageInspection(
                    statusCode,
                    "",
                    "",
                    List.of(),
                    "",
                    List.of(),
                    false,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    xRobotsTags,
                    redirectLocation);
        }

        Document page =
                Jsoup.parse(new ByteArrayInputStream(body), charset(contentType), url.toString());
        prepareTemplates(page, url);
        Element description = page.selectFirst("head meta[name=description]");
        List<PageInspection.UrlDeclaration> canonicals =
                page.select("head link[rel]").stream()
                        .filter(element -> CANONICAL_REL.matcher(element.attr("rel")).find())
                        .map(
                                element ->
                                        new PageInspection.UrlDeclaration(
                                                element.attr("href"), resolveLink(element)))
                        .toList();
        String canonical =
                canonicals.stream()
                        .filter(declaration -> declaration.resolvedUrl() != null)
                        .map(declaration -> declaration.resolvedUrl().toString())
                        .findFirst()
                        .orElse("");
        List<String> metaRobots =
                page.select("meta[name=robots], meta[name=googlebot]").stream()
                        .map(
                                element ->
                                        element.attr("name").equalsIgnoreCase("googlebot")
                                                ? "googlebot: " + element.attr("content")
                                                : element.attr("content"))
                        .toList();

        List<PageInspection.Heading> headings =
                page.select("h1, h2, h3, h4, h5, h6").stream()
                        .map(
                                element ->
                                        new PageInspection.Heading(
                                                element.normalName(), element.text()))
                        .toList();
        List<String> links =
                page.select("a[href]").stream()
                        .map(element -> InternalLinks.destination(element, url))
                        .filter(java.util.Objects::nonNull)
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
            String problem = HreflangLanguageCodes.problem(language);
            if (problem != null) {
                invalidAlternates.add(
                        new PageInspection.InvalidHreflang(
                                rawLanguage, element.attr("href"), problem));
            } else if (target == null) {
                invalidAlternates.add(
                        new PageInspection.InvalidHreflang(
                                rawLanguage,
                                element.attr("href"),
                                "Missing or invalid HTTP(S) target"));
            } else {
                alternates.add(new PageInspection.Hreflang(language, target));
            }
        }

        return new PageInspection(
                statusCode,
                page.title(),
                description == null ? "" : description.attr("content"),
                headings,
                canonical,
                links,
                true,
                List.copyOf(alternates),
                canonicals,
                List.copyOf(invalidAlternates),
                metaRobots,
                xRobotsTags,
                redirectLocation,
                statusCode >= 200 && statusCode < 300 ? contentMetrics(page, description) : null,
                statusCode >= 200 && statusCode < 300 ? InternalLinks.observe(page, url) : null);
    }

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Pattern SOFT_404 =
            Pattern.compile(
                    "\\b(?:404|page not found|page no longer available)\\b",
                    Pattern.CASE_INSENSITIVE);

    private static com.crawlsight.model.ContentMetrics contentMetrics(
            Document page, Element description) {
        // A single article may be one of several peers. Traverse their common body once.
        var roots = page.select("main, [role=main]");
        var content = roots.size() == 1 ? roots.first() : page.body();
        var text = new StringBuilder();
        new org.jsoup.select.NodeVisitor() {
            private int skipped;

            @Override
            public void head(org.jsoup.nodes.Node node, int depth) {
                com.crawlsight.Cancellation.check();
                if (ignored(node)) skipped++;
                if (skipped == 0 && node instanceof org.jsoup.nodes.TextNode value) {
                    text.append(value.getWholeText()).append(' ');
                }
            }

            @Override
            public void tail(org.jsoup.nodes.Node node, int depth) {
                if (ignored(node)) skipped--;
            }

            private boolean ignored(org.jsoup.nodes.Node node) {
                return switch (node.normalName()) {
                    case "script",
                            "style",
                            "template",
                            "nav",
                            "header",
                            "footer",
                            "aside",
                            "noscript" ->
                            true;
                    default -> false;
                };
            }
        }.traverse(content);
        String normalized =
                org.jsoup.internal.StringUtil.normaliseWhitespace(
                                java.text.Normalizer.normalize(
                                        text, java.text.Normalizer.Form.NFKC))
                        .strip()
                        .toLowerCase(java.util.Locale.ROOT);
        int words = 0;
        var matcher = WORD.matcher(normalized);
        while (matcher.find()) {
            com.crawlsight.Cancellation.check();
            words++;
        }
        String fingerprint = null;
        if (words > 0) {
            try {
                fingerprint =
                        java.util.HexFormat.of()
                                .formatHex(
                                        java.security.MessageDigest.getInstance("SHA-256")
                                                .digest(
                                                        normalized.getBytes(
                                                                java.nio.charset.StandardCharsets
                                                                        .UTF_8)));
            } catch (java.security.NoSuchAlgorithmException exception) {
                throw new IllegalStateException(exception);
            }
        }
        var missingAlt = page.select("img:not([alt])");
        var samples =
                missingAlt.stream()
                        .limit(12)
                        .map(
                                image -> {
                                    String source = image.attr("src");
                                    return source.length() > 256
                                            ? source.substring(0, 256)
                                            : source;
                                })
                        .toList();
        var html = page.selectFirst("html");
        String language = html != null && html.hasAttr("lang") ? html.attr("lang").strip() : null;
        String problem = null;
        if (language != null && !language.isEmpty()) {
            try {
                if (language.length() > 128) throw new java.util.IllformedLocaleException();
                new java.util.Locale.Builder().setLanguageTag(language);
            } catch (java.util.IllformedLocaleException exception) {
                problem = "Expected a well-formed BCP 47 language tag.";
                if (language.length() > 128) language = language.substring(0, 128);
            }
        }
        String title = page.title();
        String meta = description == null ? "" : description.attr("content").strip();
        boolean soft404 =
                SOFT_404.matcher(title).find()
                        || page.select("h1").stream()
                                .anyMatch(h1 -> SOFT_404.matcher(h1.text()).find());
        return new com.crawlsight.model.ContentMetrics(
                page.select("head title").size(),
                page.select("head meta[name=description]").size(),
                title.codePointCount(0, title.length()),
                meta.codePointCount(0, meta.length()),
                words,
                fingerprint,
                missingAlt.size(),
                samples,
                language,
                problem,
                soft404);
    }

    private static boolean shadowHost(Element host) {
        if (host == null || !host.tag().namespace().equals("http://www.w3.org/1999/xhtml")) {
            return false;
        }
        String name = host.normalName();
        return SHADOW_HOSTS.contains(name)
                || (name.indexOf('-') > 0
                        && name.charAt(0) >= 'a'
                        && name.charAt(0) <= 'z'
                        && !RESERVED_CUSTOM_NAMES.contains(name));
    }

    private static void prepareTemplates(Document page, URI url) {
        var templates = page.select("template");
        if (templates.isEmpty()) return;
        var hosts = new HashSet<Element>();
        // jsoup keeps template children in the tree. Only the first valid declarative
        // root per host contributes content, regardless of whether its API is closed.
        for (Element template : templates) {
            String mode = template.attr("shadowrootmode");
            Element host = template.parent();
            if (!(mode.equalsIgnoreCase("open") || mode.equalsIgnoreCase("closed"))
                    || !shadowHost(host)
                    || !hosts.add(host)) {
                template.remove();
            }
        }
        // Shadow metadata does not control the containing document.
        page.select("template meta, template base").remove();
        // jsoup may have applied an inert base before we discarded it.
        page.setBaseUri(url.toString());
        Element base = page.selectFirst("base[href]");
        if (base != null) {
            String href = base.absUrl("href");
            if (!href.isEmpty()) page.setBaseUri(href);
        }
    }

    static URI resolveLink(Element element) {
        // Strip HTML URL whitespace only. Keep the original attribute as evidence.
        String href =
                element.attr("href").replace("\t", "").replace("\r", "").replace("\n", "").strip();
        if (href.isEmpty()) {
            return null;
        }
        try {
            URI target = CrawlUrls.resolve(URI.create(element.baseUri()), href);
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

    static String withoutFragment(String url) {
        int fragment = url.indexOf('#');
        return fragment < 0 ? url : url.substring(0, fragment);
    }

    static boolean sameOrigin(String link, URI page) {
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
